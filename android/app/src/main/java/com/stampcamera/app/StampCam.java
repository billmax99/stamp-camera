package com.stampcamera.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Base64;
import android.util.Size;

import androidx.core.content.FileProvider;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * 原生 Camera2 相机引擎:WebView getUserMedia 在红米/vivo 上点按对焦是假动作(single-shot 与
 * AF_TRIGGER 都回 ok 但镜头不动),此插件把相机整体接管。预览经 MJPEG 裸流(127.0.0.1 随机端口,
 * WebView 对环回地址有 mixed-content 豁免)送到 JS,由页面 canvas.captureStream 回喂 <video>,
 * 美颜/人脸/裁切管线零改动;拍照直出全幅 JPEG。
 * 借鉴墨影相机 CameraEngine 的实证教训:所有预览类请求的控制面保持一致(帧率档缺失会让 HAL
 * 切裁切路径,表现为焦段突变);拍摄不必等 afState 收敛。
 * ponytail: 单连接单客户端;帧流 ~30fps 960 档 JPEG 质量 85,再高的预览帧率收益递减;
 * socket 写在相机线程上(页面读得慢时靠 TCP 缓冲兜着),要彻底解耦再拆独立发送线程
 */
@CapacitorPlugin(name = "StampCam", permissions = {
    @Permission(alias = "camera", strings = { Manifest.permission.CAMERA })
})
public class StampCam extends Plugin {
    private CameraDevice device;
    private CameraCharacteristics ch;
    private CameraCaptureSession session;
    private CaptureRequest.Builder base;      // 预览基础请求,torch/点按都从它复制
    private ImageReader frameReader, stillReader;
    private HandlerThread camThread;
    private Handler cam;
    private String facing = "back";
    private volatile boolean openPending = false;
    private volatile float zoom = 1f;         // 数字变焦倍率:预览/对焦扫描/拍照同一裁切

    // MJPEG 服务
    private ServerSocket server;
    private volatile Socket client;
    private volatile OutputStream clientOut;
    private Thread serverThread;
    private volatile long lastSent = 0;
    private static final byte[] BOUNDARY = "--stampframe\r\n".getBytes();

    @PluginMethod
    public void open(PluginCall call) {
        String want = call.getString("facing", "back");
        synchronized (this) {
            closeInternal();
            openPending = true;
        }
        final PluginCall c = call;
        final int myGen = ++openGen; // 看门狗代际:只管自己这次,别误杀下一次重试
        camPost(() -> openCamera(want, c));
        camPostDelayed(() -> {
            if (myGen == openGen && session == null) {
                closeInternal();
                fail(c, "相机 4s 未就绪(服务可能挂死),稍后重试");
            }
        }, 4000);
    }

    @PluginMethod
    public void close(PluginCall call) {
        synchronized (this) {
            closeInternal();
        }
        call.resolve();
    }

    /** 点按对焦:x/y 为取景内容(已旋转竖直、已去镜像)的归一化坐标 [0,1]。
     * 本机(onyx)实测 AF_TRIGGER+区域是假动作(镜头 2s 纹丝不动),唯一听管的是
     * manual LENS_FOCUS_DISTANCE——把扫描下沉到原生层近→远扫档选峰(与网页版 v4
     * 同算法,但没有 WebView 约束协商开销)。扫完定焦锁定(sticky),直到下次点按/拍照/翻转/重开。
     * 每次调用必定回话:resolve {best, meters}=锁定成功;resolve 空=被新点按顶替或相机关闭 */
    @PluginMethod
    public void tapFocus(PluginCall call) {
        Double x = call.getDouble("x"), y = call.getDouble("y");
        if (x == null || y == null) { call.reject("需要 x/y"); return; }
        if (session == null || device == null || frameReader == null) { call.reject("相机未开"); return; }
        int orient = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
        double sx, sy;
        if (orient == 90) { sx = y; sy = 1.0 - x; }
        else if (orient == 270) { sx = 1.0 - y; sy = x; }
        else if (orient == 180) { sx = 1.0 - x; sy = 1.0 - y; }
        else { sx = x; sy = y; }
        int fw = frameReader.getWidth(), fh = frameReader.getHeight();
        int cxPx = (int) Math.round(sx * fw), cyPx = (int) Math.round(sy * fh);
        int half = Math.max(8, Math.min(fw, fh) * 12 / 100); // 与网页版 ±12% 区域一致
        Rect region = new Rect(
            Math.max(0, cxPx - half), Math.max(0, cyPx - half),
            Math.min(fw, cxPx + half), Math.min(fh, cyPx + half));

        final int gen = ++sweepGen;
        sweepLast = "rect" + region.toString() + " fw" + fw + " fh" + fh;
        final PluginCall c = call;
        Thread t = new Thread(() -> runSweep(region, gen, c), "stampcam-sweep");
        t.setDaemon(true);
        t.start();
    }

    // ---------------- 对焦扫描(独立线程:onFrame 在相机线程更新分数,这里只等待) ----------------
    private volatile int sweepGen = 0;       // 变化 = 在跑的扫描作废(新点按/相机关闭)
    private volatile int openGen = 0;
    private volatile Rect sweepRect = null;  // 非空 = onFrame 要给这个区域打分
    private volatile double sweepScore = 0;  // 最近一帧的区域清晰度
    private volatile double sweepScoreTs = 0;
    private volatile boolean torchOn = false;
    private volatile String sweepLast = ""; // 诊断:最近一次扫描的档位分数与定档结果
    private volatile float parkedDiopter = -1; // ≥0 = 当前停在手动距离
    // 屈光度档,近→远(约合米 0.125/0.28/0.63/1.33/3.0/9)
    private static final double[] STOPS = {8.0, 3.6, 1.6, 0.75, 0.33, 0.11};

    private void runSweep(Rect region, int gen, PluginCall call) {
        try {
            double[] scores = new double[STOPS.length];
            int measured = 0;
            sweepRect = region;
            for (int i = 0; i < STOPS.length; i++) {
                if (gen != sweepGen) { call.resolve(); return; } // 被顶替/相机关闭:立刻收工,但必须回话
                applyDistance(STOPS[i]);
                scores[i] = settleScore(i == 0 ? 650 : 500, gen);
                if (gen != sweepGen) { call.resolve(); return; }
                measured = i + 1;
                double max = 0;
                for (int j = 0; j <= i; j++) max = Math.max(max, scores[j]);
                if (i >= 1 && scores[i] < max * 0.65) break; // 峰在身后
            }
            int bi = 0;
            for (int i = 1; i < scores.length; i++) if (scores[i] > scores[bi]) bi = i;
            double bs = scores[bi];
            if (bs <= 0.0001) { // 全黑/镜头被挡:交回连续
                sweepRect = null;
                restoreContinuous();
                call.resolve();
                return;
            }
            double best = STOPS[bi];
            java.util.List<String> dbg = new java.util.ArrayList<>();
            for (int i = 0; i < scores.length; i++) dbg.add((int) STOPS[i] + ":" + String.format("%.4f", scores[i]));
            if (bi == 0) { // 峰在首档:真峰可能更靠前(首档与次档之间),补测对数中点
                double mid = Math.sqrt(STOPS[0] * STOPS[1]);
                applyDistance(mid);
                double s2 = settleScore(500, gen);
                dbg.add("mid" + String.format("%.2f", mid) + ":" + String.format("%.4f", s2));
                if (s2 > bs) { bs = s2; best = mid; }
            }
            if (bi >= 1 && bi <= measured - 2) { // 抛物线需要两侧都有实测值;偏离>12% 才真动一次验证
                double vd = parabola(STOPS[bi - 1], STOPS[bi], STOPS[bi + 1], scores[bi - 1], scores[bi], scores[bi + 1]);
                if (vd > 0 && Math.abs(Math.log(vd / best)) > Math.log(1.12)) {
                    applyDistance(vd);
                    double s2 = settleScore(500, gen);
                    dbg.add("vtx" + String.format("%.2f", vd) + ":" + String.format("%.4f", s2));
                    if (s2 > bs) { bs = s2; best = vd; }
                } else if (vd > 0) dbg.add("vtxSkip" + String.format("%.2f", vd));
            }
            if (gen != sweepGen) { call.resolve(); return; }
            applyDistance(best);
            dbg.add("best" + String.format("%.2f", best));
            sweepLast = String.join(" ", dbg);
            sweepRect = null;
            JSObject r = new JSObject();
            r.put("best", best); // 折合米数,给 UI 显示"已锁定"
            r.put("meters", best > 0 ? Math.round(100.0 / best) / 100.0 : 0);
            call.resolve(r);
        } catch (Exception e) {
            if (gen == sweepGen) sweepRect = null;
            call.reject("对焦扫描失败: " + e.getMessage()); // 以前异常时不回话,页面侧的等待会永远挂着
        }
    }

    /** 等镜头到位并取稳定真值:连 3 帧波动<5% 且满 220ms(镜头机械行程 170~350ms,
     * 窗口太短会读到行程中值、峰位滞后一档),超时取尾均值;扫描被顶替即提前返回 */
    private double settleScore(long budget, int gen) throws InterruptedException {
        long t0 = System.currentTimeMillis();
        double s1 = 0, s2 = 0, s3 = 0;
        while (System.currentTimeMillis() - t0 < budget && gen == sweepGen) {
            Thread.sleep(20);
            if (sweepScoreTs < t0) continue;          // 还没有本档新帧
            s1 = s2; s2 = s3; s3 = sweepScore;
            long el = System.currentTimeMillis() - t0;
            boolean stable = el > 220 && s1 > 0
                && Math.abs(s2 - s1) < 0.05 * s1 && Math.abs(s3 - s2) < 0.05 * s2;
            if (stable) return (s1 + s2 + s3) / 3;
        }
        return (s2 + s3) / 2;
    }

    private void applyDistance(double diopter) {
        try {
            CaptureRequest.Builder b = previewBuilder();
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE, (float) diopter);
            parkedDiopter = (float) diopter;
            applyFlash(b);
            session.setRepeatingRequest(b.build(), resultCb, cam);
        } catch (Exception ignore) {}
    }

    private void restoreContinuous() {
        parkedDiopter = -1;
        refreshPreview(null);
    }

    /** 按当前状态(锁定/连续 + 手电)重发预览请求:手电、变焦改控制项都走这里,
     * 谁都不会顺手把对焦锁冲回连续(以前 setTorch 用 baseControls,锁着焦一开手电预览就跑了,
     * 而拍照仍按旧距离——预览与成片对不上) */
    private void refreshPreview(PluginCall call) {
        try {
            CaptureRequest.Builder b = previewBuilder();
            if (parkedDiopter >= 0) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, parkedDiopter);
            } else baseControls(b);
            applyFlash(b);
            session.setRepeatingRequest(b.build(), resultCb, cam);
            if (call != null) call.resolve();
        } catch (Exception e) {
            if (call != null) call.reject("相机未开");
        }
    }

    private void applyFlash(CaptureRequest.Builder b) {
        if (torchOn) b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH);
    }

    /** 数字变焦:裁传感器中央 1/zoom 区域,预览流/对焦打分/成片同一裁切。
     * 1× 不带裁切键——请求与验证过的基线逐字节一致,变焦出问题也波及不到默认档 */
    private void setCrop(CaptureRequest.Builder b) {
        if (zoom <= 1.001f) return;
        Rect a = ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (a == null) return;
        int w = Math.round(a.width() / zoom), h = Math.round(a.height() / zoom);
        b.set(CaptureRequest.SCALER_CROP_REGION, new Rect(
            a.centerX() - w / 2, a.centerY() - h / 2, a.centerX() - w / 2 + w, a.centerY() - h / 2 + h));
    }

    /** 预览类请求的共同起点:挂帧流 surface + 变焦裁切;锁焦/连续/手电各自在此之上叠控制项 */
    private CaptureRequest.Builder previewBuilder() throws CameraAccessException {
        CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        b.addTarget(frameReader.getSurface());
        setCrop(b);
        return b;
    }

    /** 对数空间抛物线顶点(0=不凹/出界);与网页版 afParabola 同式 */
    private static double parabola(double dLo, double dB, double dHi, double sLo, double sB, double sHi) {
        double x0 = Math.log(dLo), x1 = Math.log(dB), x2 = Math.log(dHi);
        double A = ((sHi - sLo) / (x2 - x0) - (sB - sLo) / (x1 - x0)) / (x2 - x1);
        if (!(A < 0)) return 0;
        double B = (sB - sLo) / (x1 - x0) - A * (x0 + x1);
        double xv = -B / (2 * A);
        return xv > x0 && xv < x2 ? Math.exp(xv) : 0;
    }

    /** 全幅拍照:返回 {b64, w, h},JPEG 已按传感器方向转正 */
    @PluginMethod
    public void capture(PluginCall call) {
        CameraCaptureSession s = session;
        CameraDevice d = device;
        if (s == null || d == null || stillReader == null) { call.reject("相机未开"); return; }
        final PluginCall c = call;
        stillReader.setOnImageAvailableListener(reader -> {
            try {
                Image img = reader.acquireLatestImage();
                if (img == null) return; // 首回调偶发无帧:不注销,等下一张
                reader.setOnImageAvailableListener(null, null);
                try (Image use = img) {
                    ByteBuffer bb = use.getPlanes()[0].getBuffer();
                    byte[] jpeg = new byte[bb.remaining()];
                    bb.get(jpeg);
                    JSObject r = new JSObject();
                    r.put("b64", Base64.encodeToString(jpeg, Base64.NO_WRAP));
                    r.put("w", use.getWidth());
                    r.put("h", use.getHeight());
                    c.resolve(r);
                    camPost(StampCam.this::restoreContinuous); // 拍完回连续:锁定完成使命,取景自适应新构图
                }
            } catch (Exception e) {
                c.reject("capture: " + e.getMessage());
            }
        }, cam);
        Double wantD = call.getDouble("diopter"); // 可选:测试/精修用,先走镜再拍
        camPost(() -> {
            try {
                if (wantD != null) {
                    applyDistance(wantD);
                    Thread.sleep(400); // 镜头机械行程
                }
                CaptureRequest.Builder b = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                b.addTarget(stillReader.getSurface());
                setCrop(b); // 成片与取景同一裁切
                if (parkedDiopter >= 0) { // 停泊手动档:拍照同距离,不跑焦
                    b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
                    b.set(CaptureRequest.LENS_FOCUS_DISTANCE, parkedDiopter);
                } else {
                    baseControls(b);
                }
                Integer orient = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
                b.set(CaptureRequest.JPEG_ORIENTATION, (orient == null ? 90 : orient + 360) % 360);
                s.capture(b.build(), null, cam);
            } catch (Exception e) {
                c.reject("capture: " + e.getMessage());
            }
        });
    }

    // 诊断与测试通道:读 HAL 真值(afState/实际镜头屈光度),手动定距离
    private volatile int lastAfState = -1;
    private volatile float lastDiopter = -1;

    @PluginMethod
    public void getState(PluginCall call) {
        JSObject r = new JSObject();
        r.put("afState", lastAfState);
        r.put("diopter", lastDiopter);
        r.put("sessionAlive", session != null);
        r.put("maxAf", ch == null ? null : ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF));
        r.put("orient", ch == null ? null : ch.get(CameraCharacteristics.SENSOR_ORIENTATION));
        r.put("sweep", sweepLast);
        r.put("zoom", zoom);
        r.put("parked", parkedDiopter); // ≥0 = 镜头正停在手动距离(定焦锁定中)
        call.resolve(r);
    }

    /** diopter>=0 = 手动定距(0=无穷远);<0 = 回连续对焦(页面"解除锁定"也走这里) */
    @PluginMethod
    public void setManual(PluginCall call) {
        Double d = call.getDouble("diopter", -1.0);
        if (session == null || device == null) { call.reject("相机未开"); return; }
        camPost(() -> {
            parkedDiopter = d >= 0 ? d.floatValue() : -1; // 与拍照/手电共用同一份"当前停在哪"的状态
            refreshPreview(call);
        });
    }

    /** 数字变焦 1~4×;没开相机时只记下,下次 open 生效 */
    @PluginMethod
    public void setZoom(PluginCall call) {
        Double z = call.getDouble("ratio", 1.0);
        zoom = (float) Math.max(1.0, Math.min(4.0, z == null ? 1.0 : z));
        if (session == null || device == null) { call.resolve(); return; }
        camPost(() -> refreshPreview(call));
    }

    private final CameraCaptureSession.CaptureCallback resultCb = new CameraCaptureSession.CaptureCallback() {
        @Override
        public void onCaptureCompleted(CameraCaptureSession ses, CaptureRequest req, TotalCaptureResult res) {
            Integer af = res.get(CaptureResult.CONTROL_AF_STATE);
            if (af != null) lastAfState = af;
            Float d = res.get(CaptureResult.LENS_FOCUS_DISTANCE);
            if (d != null) lastDiopter = d;
        }
    };

    @PluginMethod
    public void setTorch(PluginCall call) {
        Boolean on = call.getBoolean("on", false);
        torchOn = on;
        if (session == null || device == null) { call.reject("相机未开"); return; }
        Boolean has = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
        if (has == null || !has) { call.reject("无闪光灯"); return; }
        camPost(() -> refreshPreview(call));
    }

    /** 申请相机权限(取景状态层"去开启相机权限"按钮调用);返回 {granted} */
    @PluginMethod
    public void askCamera(PluginCall call) {
        if (hasCamPermission()) { answerCamera(call, true); return; }
        requestPermissionForAlias("camera", call, "cameraAnswer");
    }
    @PermissionCallback
    private void cameraAnswer(PluginCall call) { answerCamera(call, hasCamPermission()); }
    private boolean hasCamPermission() {
        return getContext().checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }
    private static void answerCamera(PluginCall call, boolean granted) {
        JSObject r = new JSObject();
        r.put("granted", granted);
        call.resolve(r);
    }

    /** 系统分享面板:图片落缓存目录 → FileProvider content:// → ACTION_SEND 选择器(微信/QQ 直接选)。
     * WebView 里没有 Web Share,这是 APK 内唯一能"真分享"的路 */
    @PluginMethod
    public void share(PluginCall call) {
        String b64 = call.getString("b64");
        String name = call.getString("name", "stamp.png").replaceAll("[/\\\\]", "_");
        if (b64 == null || b64.isEmpty()) { call.reject("缺图片"); return; }
        try {
            File dir = new File(getContext().getCacheDir(), "shares");
            File[] olds = dir.listFiles(); // 分享面板是异步读文件的:只清一小时前的旧图
            if (olds != null) for (File o : olds) if (System.currentTimeMillis() - o.lastModified() > 3600_000L) o.delete();
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("建不了缓存目录");
            File f = new File(dir, name);
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write(Base64.decode(b64, Base64.DEFAULT));
            }
            Uri uri = FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", f);
            Intent it = new Intent(Intent.ACTION_SEND)
                .setType(name.endsWith(".jpg") || name.endsWith(".jpeg") ? "image/jpeg" : "image/png")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            getActivity().startActivity(Intent.createChooser(it, "分享邮票"));
            call.resolve();
        } catch (Exception e) {
            call.reject("share: " + e.getMessage());
        }
    }

    // ---------------- 内部:相机生命周期 ----------------

    private void camPostDelayed(Runnable r, long ms) {
        camPost(() -> cam.postDelayed(r, ms));
    }

    private void camPost(Runnable r) {
        if (camThread == null) {
            camThread = new HandlerThread("stampcam");
            camThread.start();
            cam = new Handler(camThread.getLooper());
        }
        cam.post(r);
    }

    @SuppressLint("MissingPermission")
    private void openCamera(String want, PluginCall call) {
        try {
            if (!hasCamPermission()) { fail(call, "无相机权限"); return; } // 快速失败:别去碰相机服务,页面按权限缺失提示
            CameraManager mgr = getContext().getSystemService(CameraManager.class);
            if (mgr == null) { fail(call, "无相机服务"); return; }
            int lens = "front".equals(want) ? CameraMetadata.LENS_FACING_FRONT : CameraMetadata.LENS_FACING_BACK;
            String id = null;
            for (String cand : mgr.getCameraIdList()) {
                CameraCharacteristics cc = mgr.getCameraCharacteristics(cand);
                Integer f = cc.get(CameraCharacteristics.LENS_FACING);
                if (f != null && f == lens) { id = cand; ch = cc; break; }
            }
            if (id == null) { fail(call, "没有这颗镜头"); return; }
            facing = want;
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size frame = pickSize(map.getOutputSizes(ImageFormat.YUV_420_888), 1280, 960);
            Size still = largest(map.getOutputSizes(ImageFormat.JPEG));
            frameReader = ImageReader.newInstance(frame.getWidth(), frame.getHeight(), ImageFormat.YUV_420_888, 3);
            stillReader = ImageReader.newInstance(still.getWidth(), still.getHeight(), ImageFormat.JPEG, 2);
            frameReader.setOnImageAvailableListener(this::onFrame, cam);
            mgr.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice dev) {
                    device = dev;
                    try {
                        dev.createCaptureSession(Arrays.asList(frameReader.getSurface(), stillReader.getSurface()),
                            new CameraCaptureSession.StateCallback() {
                                @Override public void onConfigured(CameraCaptureSession ses) {
                                    session = ses;
                                    try {
                                        base = previewBuilder();
                                        baseControls(base);
                                        session.setRepeatingRequest(base.build(), resultCb, cam);
                                        startServer();
                                        JSObject r = new JSObject();
                                        r.put("streamUrl", "http://127.0.0.1:" + server.getLocalPort() + "/mjpeg");
                                        r.put("w", frame.getWidth());
                                        r.put("h", frame.getHeight());
                                        call.resolve(r);
                                    } catch (Exception e) { fail(call, "session: " + e.getMessage()); }
                                }
                                @Override public void onConfigureFailed(CameraCaptureSession ses) { fail(call, "会话配置失败"); }
                            }, cam);
                    } catch (Exception e) { fail(call, e.getMessage()); }
                }
                @Override public void onDisconnected(CameraDevice dev) { dev.close(); }
                @Override public void onError(CameraDevice dev, int err) { fail(call, "相机错误 " + err); }
            }, cam);
        } catch (Exception e) {
            fail(call, e.getMessage());
        }
    }

    private void fail(PluginCall call, String msg) {
        openPending = false;
        openGen++; // 这次已回话:作废它自己的看门狗,别 4s 后再拒一次
        call.reject(msg);
    }

    /** 连续对焦 + 自动曝光的基线控制组 */
    private void baseControls(CaptureRequest.Builder b) {
        b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
    }

    private void onFrame(ImageReader reader) {
        try (Image img = reader.acquireLatestImage()) {
            if (img == null) return;
            Rect sr = sweepRect;
            if (sr != null) { // 对焦扫描中:先给点击区打分(便宜,只在区域内采样)
                // 全区域打分(±12%):实测收紧到中心反而漏拍"中央偏一点"的主体,
                // 锁定与成片最优脱节(2026-10-23 两轮成片对照),别再收紧
                sweepScore = yScore(img.getPlanes()[0], sr);
                sweepScoreTs = System.currentTimeMillis();
            }
            long now = System.currentTimeMillis();
            if (clientOut == null || now - lastSent < 33) return; // 帧流限速 ~30fps
            lastSent = now;
            byte[] jpeg = yuvToJpeg(img);
            if (jpeg == null) return;
            OutputStream os = clientOut;
            if (os == null) return;
            synchronized (os) {
                os.write(BOUNDARY);
                os.write(("Content-Type: image/jpeg\r\nContent-Length: " + jpeg.length + "\r\n\r\n").getBytes());
                os.write(jpeg);
                os.write("\r\n".getBytes());
                os.flush();
            }
        } catch (Exception ignore) {
            // 客户端断开等:丢帧继续
        }
    }

    /** Y 平面区域清晰度:梯度/亮度归一(与网页版 regionSharpness 同判据),~64×64 采样 */
    private static double yScore(Image.Plane yp, Rect r) {
        ByteBuffer b = yp.getBuffer();
        int rs = yp.getRowStride();
        int step = Math.max(1, Math.min(r.width(), r.height()) / 64);
        double grad = 0, lum = 0;
        long n = 0;
        for (int y = r.top; y + step < r.bottom; y += step) {
            int base = y * rs;
            int baseD = (y + step) * rs;
            for (int x = r.left; x + step < r.right; x += step) {
                int v = b.get(base + x) & 0xff;
                lum += v;
                grad += Math.abs(v - (b.get(base + x + step) & 0xff)) + Math.abs(v - (b.get(baseD + x) & 0xff));
                n++;
            }
        }
        return n == 0 ? 0 : grad / (lum + 1);
    }

    private byte[] yuvToJpeg(Image img) {
        try {
            int w = img.getWidth(), h = img.getHeight();
            byte[] nv21 = new byte[w * h * 3 / 2];
            Image.Plane[] pl = img.getPlanes();
            copyY(pl[0], nv21, w, h);
            interleaveUV(pl[2], pl[1], nv21, w, h); // planes[2]=V 在前 = NV21
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            new android.graphics.YuvImage(nv21, ImageFormat.NV21, w, h, null)
                .compressToJpeg(new Rect(0, 0, w, h), 85, bos);
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    /** Y 平面逐行拷:兼容 rowStride≠宽度(HAL 对齐填充)与 pixelStride≠1(极少数) */
    private static void copyY(Image.Plane p, byte[] dst, int w, int h) {
        ByteBuffer b = p.getBuffer();
        int rs = p.getRowStride(), ps = p.getPixelStride();
        int pos = 0;
        for (int row = 0; row < h; row++) {
            int base = row * rs;
            for (int col = 0; col < w; col++) {
                int i = base + col * ps;
                dst[pos++] = i < b.limit() ? b.get(i) : (byte) 16;
            }
        }
    }

    /** U/V 平面交织成 NV21 尾段;越界补中性色,不让单帧异常毁掉整条流 */
    private static void interleaveUV(Image.Plane v, Image.Plane u, byte[] dst, int w, int h) {
        ByteBuffer vb = v.getBuffer(), ub = u.getBuffer();
        int vrs = v.getRowStride(), vps = v.getPixelStride();
        int urs = u.getRowStride(), ups = u.getPixelStride();
        int pos = w * h;
        for (int row = 0; row < h / 2; row++) {
            for (int col = 0; col < w / 2; col++) {
                int vi = row * vrs + col * vps;
                int ui = row * urs + col * ups;
                boolean ok = vi < vb.limit() && ui < ub.limit();
                dst[pos++] = ok ? vb.get(vi) : (byte) 128;
                dst[pos++] = ok ? ub.get(ui) : (byte) 128;
            }
        }
    }

    // ---------------- 内部:MJPEG 服务(127.0.0.1,单客户端) ----------------

    private void startServer() {
        stopServer();
        try {
            server = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
            serverThread = new Thread(() -> {
                try {
                    Socket s = server.accept();
                    s.setTcpNoDelay(true);
                    OutputStream os = s.getOutputStream();
                    os.write("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=stampframe\r\nAccess-Control-Allow-Origin: *\r\n\r\n".getBytes());
                    os.flush();
                    client = s;
                    clientOut = os;
                    // 读端不消费也不退出;断开由写失败感知
                    byte[] sink = new byte[4096];
                    while (s.getInputStream().read(sink) >= 0) { }
                } catch (Exception ignore) {
                } finally {
                    dropClient();
                }
            }, "stampcam-mjpeg");
            serverThread.start();
        } catch (Exception ignore) {
        }
    }

    private void dropClient() {
        try { if (clientOut != null) clientOut.close(); } catch (Exception ignore) {}
        try { if (client != null) client.close(); } catch (Exception ignore) {}
        clientOut = null;
        client = null;
    }

    private void stopServer() {
        dropClient();
        try { if (server != null) server.close(); } catch (Exception ignore) {}
        try { if (serverThread != null) serverThread.interrupt(); } catch (Exception ignore) {}
        server = null;
        serverThread = null;
    }

    private void closeInternal() {
        sweepGen++; // 在跑的对焦扫描作废(否则它会挪到新会话上继续拉镜片,停在过期的距离)
        sweepRect = null;
        stopServer();
        try { if (session != null) session.close(); } catch (Exception ignore) {}
        try { if (device != null) device.close(); } catch (Exception ignore) {}
        try { if (frameReader != null) frameReader.close(); } catch (Exception ignore) {}
        try { if (stillReader != null) stillReader.close(); } catch (Exception ignore) {}
        session = null;
        device = null;
        frameReader = null;
        stillReader = null;
        base = null;
        openPending = false;
    }

    @Override
    protected void handleOnDestroy() {
        synchronized (this) { closeInternal(); }
        if (camThread != null) camThread.quitSafely();
        super.handleOnDestroy();
    }

    // ---------------- 工具 ----------------

    private static Size pickSize(Size[] sizes, int tw, int th) {
        Size best = null;
        long bestScore = Long.MAX_VALUE;
        for (Size s : sizes) {
            if (s.getWidth() > 1920) continue; // 帧流够用就好,大图浪费 CPU
            long d = Math.abs((long) s.getWidth() * th - (long) s.getHeight() * tw);
            long score = d * 1000 + Math.abs(s.getWidth() - tw);
            if (score < bestScore) { bestScore = score; best = s; }
        }
        return best != null ? best : sizes[0];
    }

    private static Size largest(Size[] sizes) {
        Size best = sizes[0];
        for (Size s : sizes) if (s.getWidth() * s.getHeight() > best.getWidth() * best.getHeight()) best = s;
        return best;
    }
}
