# TODO · 邮票相机

## 当前状态

- 网页版功能完备:三屏流程(拍照裁切成票/邮册)、5 套模板、4 套整体风格、
  全维度定制(齿孔·外形·内窗·纸面·背景·邮戳·盖戳力度·磨损·文字与票体拖转)、
  纸品(明信片/首日封/拍立得/四连整版)、真美颜(磨皮美白 4 档+瘦脸滑杆)·
  滤镜(电影感/蓝调/暖调)·
  真人像虚化·贴饰跟脸·手电筒·九宫格构图线·显影动画·定时·分享、
  以吻封笺唇形票 + 拍嘴唇做专属吻章(色度抠图)
- 真机点击对焦 v5·原生通道:APK 内相机层整体换成原生 Camera2 插件(StampCam.java,
  Java 写、零新依赖),点按对焦在原生层近→远扫档选峰(与 v4 同算法:稳定判据/提前
  退出/对数抛物线,但没有 WebView 约束协商开销);预览走 127.0.0.1 MJPEG 帧流
  →canvas→captureStream 回喂原 <video>,美颜/人脸/裁切/点击映射零改动;拍照
  直取全幅 JPEG(4096 档),前后摄都可用(WebView 时代只暴露后摄)。
  onyx 实锤:AF_TRIGGER+区域在这台红米也是假动作(2s 镜头纹丝不动),唯一听管的
  是 manual LENS_FOCUS_DISTANCE;网页/iOS 自动回退 getUserMedia+v4 老路。
  **点按=定焦锁定(sticky)**:扫完锁死在点击距离直到下次点按/拍照/翻转/重开,
  拍照后自动回连续(拍完=重新构图);定稿教训:停泊 2.5s 就交回连续会被 HAL 把
  焦点拉回中心(点按被撤销),中景"峰不可辨回连续"=白点,两者都是"点了没反应"
  的直接元凶(用户真机反馈+复现定位)
- 全面审计(界面/功能/操作,详见已完成末条):取景窗固定 3:4=成片比例(所见即所得)、
  定制设置跨启动保留、数字变焦 1~4×(按钮循环/双指捏合)、邮册迁 IndexedDB+缩略图、
  APK 内分享走系统面板、相机权限走 Capacitor 权限 API+取景状态层(启动中/无权限/
  失败+重试)、帧泵"最新帧优先"、手电/变焦不破定焦锁定、返回键直接回相机、抽屉分类导航条
- Android:`邮票相机-debug.apk`(约 16MB,包名带 .debug 后缀,与正式版并存互不覆盖)
  debug 签名,已在 vivo/红米 真机端到端验证;
  MediaPipe(wasm+人脸/分割模型)打包在 vendor/ 经 www 进 APK,加载失败自动降级
- 工作流:AGENTS.md / WRAP.md / TODO.md 就位(本文件),双电脑同步

## 已完成

- [x] 风格模板 8 套:新增 🥂 熟女时代/🌑 暗黑夜曲/🌹 摩登玫瑰
      (模板可带 beauty/markInk/ink 字段随套生效;纸面+3 背景+2;
      深色纸面浅色印字 inkColor 机制)
- [x] 饰品 20 个:14 跟脸 emoji(含礼帽/钻坠/骷髅贴/蝙蝠/弯月)+
      毛绒耳包/发箍(468点耳廓额顶 canvas 手绘)+ 4 固定
- [x] 五官级妆效:FaceLandmarker 468 点;腮红/口红/暗黑唇/眼影
      (唇类共用唇形路径、色随表行);贴饰随头倾斜旋转
- [x] 幽冥戳(☠️ 骷髅+日期+UNDERWORLD);暗黑夜曲配冥府邮局/拾叁面值
- [x] 自选票形:选图(透明PNG/黑白剪影自动转)当邮票外形,齿孔沿形过滤
- [x] 应用图标:邮戳红底+奶油齿孔邮票+红相机(矢量设计,CDP 确定性渲染
      15 个 mipmap 尺寸,自适应背景色同步),真机应用信息页验证
- [x] release 签名 APK:stamp-release.keystore(密码在 local.md,勿丢勿提交),
      build.gradle 检测 keystore.properties 自动签名、缺文件回退 debug;
      真机验证:覆盖安装、相机、点击对焦、出票全链路正常
- [x] 真人像虚化:MediaPipe selfie_segmenter 打包进 APK 替换伪景深
      (面积护栏 2%~92% 之外回退伪景深,拍静物不出鬼图)
- [x] 贴饰跟脸:BlazeFace 人脸检测(取景实时 overlay + 成片烙印),
      STICKERS 表 fx/fy/fs 锚点,无脸回退固定坐标
- [x] 借鉴同类 app 四件套:手电筒补光(torch)/ 复古色调滤镜 / 九宫格构图线 /
      拍立得显影动画(调研:Stampo/Stamp 邮票相机/NOMO/Dazz)
- [x] 开屏"播放按钮"修复(video 首帧前隐藏 + 后台回来自动重启相机)
- [x] 取景邮票框(随外形/内窗设置实时变化)
- [x] 真机点击对焦(单向推进,1.2~1.5s)
- [x] 吻痕精修:抠图后画笔编辑器(擦除/还原两笔刷,"还原"回到刚抠好状态)
- [x] 邮册整理:多选(✓角标)/全选/批量删除,选中邮票拼成"整版票"分享;
      邮票屏加"贴纸"一键导出透明 PNG(手账向)
- [x] 寄语(手写涂鸦笔,调研出的流行缺口):邮票屏 ✍️ 手指当笔在票面上
      写字画画,4 笔色(DOODLE_COLORS 表)+粗细+撤销/清空,笔迹烙进票面
      (印刷与邮戳之下,先写字后盖戳),随存册/下载/贴纸/分享全带笔迹
- [x] 真美颜三件套:磨皮美白(SKIN 表 4 档,YCbCr 肤色掩码+低频层融合
      +sobel 边缘保护,非肤色不磨)+ 瘦脸滑杆(468 点咬肌双圆后向映射,
      五官零位移)+ 导入照片静态检测;顺手修了 idOf 严格匹配导致手选
      滤镜/虚化档从未生效的旧 bug(beauty/blurBg/skin 的 id 统一字符串)
- [x] 取景器 WebGL 实时美颜预览:GPU 片元着色器(16 采样近似磨皮+同款
      肤色掩码/边缘保护+瘦脸位移,与 CPU 成片同公式),瘦脸圆心每帧读
      lastFaceBox;开启美颜时 video 藏起由 warpCv 显示,色调滤镜同步;
      无 WebGL/关美颜/非相机屏自动退回原始画面;成片仍走 CPU 全分辨率
- [x] 真机反馈 8 项修复:取景窗独立容器留边(#vfBox,顶/底栏不再叠画面);
      虚拟键/键盘安全区(env+adjustResize);邮戳长按 550ms 进抽屉定制节
      (单击换样式/拖动不变);抽屉输入框键盘弹起自动滚进可视区;
      下载真机可用(MainActivity DownloadListener 接 data:URL 存
      Pictures/邮票相机,API29+ MediaStore);分享兜底改存相册(弃图片
      剪贴板假成功);存册 toast 澄清应用内邮册语义;返回键回上一屏
      (pushState/popstate 栈,相机屏无历史时仍可正常退出)
- [x] "对不准"排查定案(commit 711ab00):成片对照实验两轮实证"锁定距离=成片最清晰
      距离",机制无错;实修三处:open 看门狗误杀下一次重试(加代际)、启动失败黑屏
      5s+(在飞标志+即重试+3s 看门狗,修后 2s 出图)、capture 偶发空帧拒拍;
      预览 q75→85;实验教训:打分区收紧到中心会与成片最优脱节,保持 ±12% 全区域。
      固有边界(非 bug):手持移动后锁定不追(再点即重锁);低纹理目标(平滑的脸)
      可能输给旁边高对比杂物——对比度 AF 无 PDAF 的物理极限
- [x] 点击对焦 v5·原生通道(用户定稿"像墨影那样,不管代价"):StampCam.java
      Camera2 引擎(open/tapFocus 扫描/capture 全幅/torch/setManual·getState 调试),
      MainActivity super.onCreate 前注册插件,Manifest 加 cleartext(loopback MJPEG);
      踩坑记:①Capacitor 7 插件必须 super.onCreate 前 registerPlugin 否则进不了桥
      ②loopback MJPEG 必须带 Access-Control-Allow-Origin: *(https://localhost 页面
      跨 origin fetch,CORS 缺头=Failed to fetch,曾据此误判成网络层问题)
      ③帧泵失败重试要有退避,否则每 500ms 关重开相机会把 HAL 搅死(CAMERA_DISCONNECTED)
      ④onyx 的 AF_TRIGGER+区域假动作,manual 屈光度是唯一真通道;CaptureResult 的
      LENS_FOCUS_DISTANCE 回报有时滞后数秒,别当实时真值
      真机验证:点近物从无穷远拉回到正确距离(清晰度 2.1 倍)、torch、前摄镜像、
      全幅拍照出票 1.5s、录屏对照预览正立无坏色;帧流 ~23.5fps 960 档
- [x] 下载/分享改透明纯票(用户定稿):齿孔打穿孔外全透明,像真邮票;
      原"贴纸"按钮功能重复已删;桌布版只留邮册存档(现为 thumbOf 缩略图)。
      真机验证:下载 PNG 边缘 alpha 呈齿/孔交替,票面 255 四角 0
- [x] 分享图定稿=透明纯票+轮廓投影(四轮拉锯,用户最终拍板):透明纯票经系统面板发到
      微信被铺成白底,用户先报"齿边不见了";试过带背景版(齿孔填背景色,否)、
      透明纯票+投影(用户一度否掉要全透明,试完全透明后又要求改回这版)→ 定稿
      composeShare:四周留 14px,投影渗进齿孔衬出齿形;红米真机取文件铺白底验证清晰。
      以后别再动:用户不要"换深色纸面"也不要"分享时选透明/带背景"
- [x] 全面审计落地(界面/功能/操作 20+ 项,红米 onyx 真机验证):
      界面——取景窗固定 3:4(=成片比例:任意比例相机帧经 object-fit:cover 恰好露出
      中央 3:4,旧 cover 点击映射原样成立);对焦环对焦中脉冲、锁定转金黄并带距离标签,
      顶部「🔒 已锁焦 0.13m · 点击解除」胶囊;取景状态层(启动中/没权限/没起来+重试)
      取代黑屏干等;右上角变焦胶囊;定时秒数角标;抽屉 6 项分类导航条(sticky,点击跳节)
      功能——定制设置跨启动保留(settingsV1 + mergeSettings 纯函数清洗:下线 id 剔除、
      定时/连拍模式不跨启动、损坏回默认);修 stampSize 默认值写成数字 1 被兜底成首档
      "小巧"(默认票小 15%)的旧 bug;数字变焦 1~4×(原生裁传感器中央,1× 不带裁切键、
      与基线请求逐字节一致);邮册迁 IndexedDB(store 'album',localStorage 回退+一次性
      迁移,写成功才删旧键)+宽 220 缩略图;APK 分享改系统分享面板(FileProvider+
      ACTION_SEND,失败兜底老路);相机权限走 Capacitor 权限 API;帧泵 latestFrame 只解码
      最后一张完整 JPEG(丢积压防滞后),非相机屏只排空不解码;起流失败 500ms 自动重连、
      起流中翻转/重开请求排队;原生 previewBuilder 统一构造预览请求,手电/变焦保持手动档
      操作——点按=锁定并常驻距离标签(点标签解除),快门等对焦完成(实测 ~860ms)再拍;
      返回键在邮票屏/邮册屏直接回相机(重拍同),返回栈不再层层增长;定时倒计时再点快门
      取消;寄语画布每次打开复位缩放/平移;手电图标随模式切换(🔦常亮/⚡闪光/💡屏幕)
      验证:IAB 假 StampCam 插件+假 MJPEG 流端到端;真机锁定 0.13m、锁定中开手电/切
      变焦仍手动档、2×/4× 成片与取景一致、系统分享面板弹出、权限固定拒绝→提示+重试、
      正式版拍照→存册→杀进程重启仍在;test.js 9/9(新增 mergeSettings/latestFrame 两组)

## 待办

- [中] iOS 版(需 Mac + Xcode + 开发者账号,`npx cap add ios`)
- [低] 审计遗留建议(评估后未做,按需再排):①MJPEG 帧流的 socket 写仍在相机线程,
      帧率高时可能拖慢取景回调 → 拆独立发送线程 ②全幅 JPEG 经桥传 base64 的耗时
      未量化,嫌慢可改原生落盘只传路径 ③删除确认框按钮是英文 OK/Cancel(Capacitor
      内置 AlertDialog,要中文得自画确认层) ④双指捏合变焦只在桌面单指模拟验证过,
      真机多触点待试 ⑤网页路径"相机起不来"toast 与状态层提示重复

## 已知坑点

- 构建必须用 JDK21(`jdk21/jdk-21.0.2`,不进仓库;详见 打包说明.md),
  系统默认 JDK17 跑不动 Capacitor 7.6.9、JDK25 跑不动 Gradle 8.11
- 打包同步要带模型:`cp -r vendor www/`(MediaPipe wasm+模型,见 打包说明.md)
- WebView 的 MediaPipe **GPU delegate 必报 graph 错**(VIDEO 模式),
  FaceDetector/ImageSegmenter 都要固定 CPU delegate(真机实测)
- selfie 分割模型对"无人场景"(拍静物)输出不可信(桌面帧全 1),
  已加人像面积护栏兜底;虚化效果请拿真人验收
- 项目路径含中文:`android/gradle.properties` 已加 `android.overridePathCheck=true`
- vivo 安装 adb 包会弹"安全守护"确认,需勾选+继续安装(可自动化点击)
- vivo 相机服务偶发挂死(getUserMedia 60s 无响应),force-stop 重开即恢复
- Android WebView 只暴露后摄:仅网页/iOS 回退路径如此,APK 内 v5 原生通道后前后摄都可用
- 定制存档恢复:mergeSettings(null,…) 返回的是默认值拷贝而非 null,loadSettings 必须先判
  localStorage 有没有存档——否则"首次启动"被当成"有存档",模板内容被清空
- MIUI 正式版覆盖安装后会重弹相机权限框(自动化脚本的点击会点到对话框上),adb 验证前
  先看 `dumpsys package <pkg>` 的 grant 状态
- uiautomator dump 在显影动画等画面变动期间拿不到空闲状态会失败(ui.xml 是旧的):
  检测"dumped"字样并重试;取坐标按 resource-id 匹配(emoji 在 dump 里是 `&#128238;` 形式)
- 模拟"用户固定拒绝权限":`pm set-permission-flags <pkg> android.permission.CAMERA
  user-fixed`(真人在手机旁顺手点了允许,就点不出拒绝分支)
- ZCode 内嵌浏览器自动化假象:定时器约 1 秒一拍、CSS 动画/smooth 滚动不推进、
  canvas.toBlob 一帧约 1 秒、evaluate 内 await 超 3 秒会超时 → 用确定性手法绕
  (预填流、动画 finish()、记录 scrollTo 目标、多步短 evaluate);假 fetch 桩必须响应 abort
- 定制抽屉加新选项的套路:往 CORE 区对应表加一行 → buildChips 自动出芯片
  → test.js 的表断言自动校验;改 drawPrint 后必跑 `node test.js`(齿孔安全区断言)
