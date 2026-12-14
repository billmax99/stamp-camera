// 邮票相机 · 核心数据自检(直接从 index.html 抽取 CORE 块,防止两处分头实现走偏)
// 运行:node test.js
const fs = require('fs');
const path = require('path');
const assert = require('assert');

const html = fs.readFileSync(path.join(__dirname, 'index.html'), 'utf8');
const m = html.match(/\/\*CORE-START\*\/([\s\S]*?)\/\*CORE-END\*\//);
assert.ok(m, 'index.html 里找不到 CORE 标记块');
(0, eval)(m[1]);
assert.strictEqual(typeof perforationPath, 'function', 'CORE 块应定义 perforationPath');
for (const t of ['PERF_STYLES', 'CUT_MODES', 'MARK_STYLES', 'MARK_POS', 'MARK_INK', 'WEAR', 'SHAPES', 'WINDOWS',
  'PAPERS', 'BACKDROPS', 'SHUTTER_STYLES', 'BEAUTY', 'BLUR_BG', 'STICKERS', 'SIZE_PRESETS',
  'SHOOT_MODES', 'GRID_OPTS', 'MAKEUP', 'PRODUCTS', 'STYLES', 'TEMPLATES', 'DOODLE_COLORS', 'SKIN']) {
  assert.ok(Array.isArray(eval(t)), `CORE 块应导出表 ${t}`);
}
{
  assert.ok(SKIN.some(s => s.id === '0' && !s.mix), '磨皮档位必须含"关闭"');
  for (const s of SKIN) assert.ok(s.name && typeof s.mix === 'number' && s.mix >= 0 && s.mix < 1,
    `磨皮档位非法(0≤mix<1): ${JSON.stringify(s)}`);
  console.log(`✓ 磨皮档位 ${SKIN.length} 级,mix 合法`);
}
for (const d of DOODLE_COLORS) {
  assert.ok(d.id && d.name, `寄语笔色缺 id/name: ${JSON.stringify(d)}`);
  assert.ok(/^#[0-9a-f]{6}$/i.test(d.c), `寄语笔色 ${d.id} 色值非法`);
}
console.log(`✓ 寄语笔色 ${DOODLE_COLORS.length} 种,色值合法`);

// 齿孔 → 周长弧长坐标(顺时针,顶边起点)
function arc(h, W, H) {
  if (h.y === 0) return h.x;
  if (h.x === W) return W + h.y;
  if (h.y === H) return W + H + (W - h.x);
  return 2 * W + H + (H - h.y);
}

// 1) 真实邮票尺寸:数量正确、相邻(含首尾环绕)间距均匀、顺时针排布
{
  const W = 382, H = 510, s = 25;
  const holes = perforationPath(W, H, s);
  const P = 2 * (W + H), n = Math.max(8, Math.round(P / s));
  assert.strictEqual(holes.length, n, '齿孔数量');
  const arcs = holes.map(h => arc(h, W, H));
  for (let i = 0; i < n; i++) {
    const next = arcs[(i + 1) % n];
    const gap = i === n - 1 ? next + P - arcs[i] : next - arcs[i];
    assert.ok(Math.abs(gap - P / n) < 1e-9, `间距不均匀: ${gap} vs ${P / n}`);
  }
  console.log(`✓ 齿孔 ${n} 个,弧长间距 ${(P / n).toFixed(2)}px 均匀,顺时针排布`);
}

// 2) 每个齿孔都恰好落在矩形边框线上
{
  for (const h of perforationPath(382, 510, 25)) {
    assert.ok(h.x === 0 || h.x === 382 || h.y === 0 || h.y === 510, '离边点: ' + JSON.stringify(h));
  }
  console.log('✓ 所有齿孔都落在边框上');
}

// 3) 极小尺寸下限生效,起点在顶边
{
  const holes = perforationPath(40, 40, 25);
  assert.strictEqual(holes.length, 8, '下限 8 个');
  assert.strictEqual(holes[0].y, 0, '起点应在顶边');
  console.log('✓ 极小尺寸下限生效,起点在顶边');
}

// 4) 齿孔样式表:字段齐全、id 唯一、孔互不重叠
{
  const ids = new Set();
  for (const p of PERF_STYLES) {
    for (const k of ['id', 'name', 'shape', 'gap']) assert.ok(p[k] != null, `齿孔样式缺字段 ${k}: ${JSON.stringify(p)}`);
    assert.ok(!ids.has(p.id), '齿孔样式 id 重复: ' + p.id);
    ids.add(p.id);
    if (p.shape === 'none') continue;
    if (p.shape === 'circle') assert.ok(p.gap >= p.r * 2.2, `圆孔重叠: ${p.id}`);
    else assert.ok(p.w > 0 && p.gap >= p.w * 1.1, `异形孔重叠或缺宽: ${JSON.stringify(p)}`);
  }
  console.log(`✓ 齿孔样式 ${PERF_STYLES.length} 种(含光边),尺寸/齿距合法`);
}

// 5) 各表字段与取值合法
{
  for (const c of CUT_MODES) assert.ok(typeof c.dur === 'number' && c.dur >= 0 && typeof c.rev === 'boolean', `裁切方式非法: ${JSON.stringify(c)}`);
  assert.ok(MARK_STYLES.some(x => x.id === 'none'), '邮戳样式必须包含"不加盖"');
  assert.ok(MARK_POS.some(p => p.id === 'custom'), '邮戳位置必须包含"拖动摆放"(拖动交互的落点)');
  for (const p of MARK_POS) if (!['random', 'custom'].includes(p.id)) {
    for (const k of ['fx', 'fy', 'rot']) assert.ok(typeof p[k] === 'number', `邮戳位置缺 ${k}`);
    assert.ok(p.fx > 0 && p.fx < 1 && p.fy > 0 && p.fy < 1, `邮戳位置比例越界: ${JSON.stringify(p)}`);
  }
  for (const s of SHAPES) for (const k of ['win', 'cy', 'inset', 'dy', 'fs']) assert.ok(typeof s[k] === 'number', `外形缺数值字段 ${k}`);
  for (const p of PAPERS) assert.ok(/^#[0-9a-f]{6}$/i.test(p.fill), `纸面颜色非法: ${p.id}`);
  for (const b of BACKDROPS) assert.ok(typeof b.css === 'string' && b.css.length > 5, `背景缺 css: ${b.id}`);
  for (const s of SHUTTER_STYLES) assert.ok('cls' in s && 'inner' in s, `快门样式缺字段: ${s.id}`);
  for (const b of BEAUTY.concat(BLUR_BG)) assert.ok(b.name && b.id != null, `美颜/虚化缺字段: ${JSON.stringify(b)}`);
  for (const s of STICKERS) for (const k of ['e', 'name', 'x', 'y', 's']) assert.ok(s[k] != null, `贴饰缺字段 ${k}`);
  for (const s of STICKERS) if (s.fx !== undefined) {
    // 跟脸贴饰:锚点相对脸框,fs 相对脸宽;fx/fy 允许为负或>1(耳侧/头顶/框外)
    for (const k of ['fy', 'fs']) assert.ok(typeof s[k] === 'number', `跟脸贴饰 ${s.id} 缺 ${k}`);
    assert.ok(s.fx >= -0.5 && s.fx <= 1.5, `跟脸贴饰 ${s.id} fx 越界`);
    assert.ok(s.fs > 0 && s.fs <= 1.5, `跟脸贴饰 ${s.id} fs 越界`);
  }
  for (const s of SIZE_PRESETS) assert.ok(s.k > 0.5 && s.k < 1.5, `邮票大小越界: ${JSON.stringify(s)}`);
  { // 默认档位必须是表内 id:曾写成数字 1,被 idOf 兜底成首档"小巧",默认票就小了 15%
    const sm = html.match(/stampSize: '([^']+)'/);
    assert.ok(sm && SIZE_PRESETS.some(s => s.id === sm[1]), 'settings.stampSize 默认值必须是 SIZE_PRESETS 里的 id');
  }
  assert.ok(SHOOT_MODES.some(s => s.id === 'single') && SHOOT_MODES.some(s => s.id === 'sheet4'), '拍摄模式需含单张与四连张');
  assert.ok(PRODUCTS.some(p => p.id === 'stamp'), '纸品需含单枚邮票');
  assert.strictEqual(new Set(PRODUCTS.map(p => p.id)).size, PRODUCTS.length, '纸品 id 需唯一');
  for (const arr of [MARK_INK, WEAR]) {
    assert.ok(arr.every(x => x.id && x.name), `表缺 id/name: ${JSON.stringify(arr)}`);
    assert.strictEqual(new Set(arr.map(x => x.id)).size, arr.length, '表 id 重复');
  }
  // 齿孔不可及深度:底部文字(基线=464+31,小字8px)必须低于最大齿孔侵入线 510-14=496
  {
    const maxR = Math.max(...PERF_STYLES.filter(p => p.shape === 'circle').map(p => p.r));
    const intrusion = 510 - maxR;           // 底边齿孔能摸到的最高 y
    const subBaseline = 464 + 31;           // 小字基线
    assert.ok(subBaseline <= intrusion + 1, `小字基线 ${subBaseline} 会被齿孔(${intrusion})割到`);
    const mainBaseline = 464 + 20, mainFont = 21, desc = 4;
    assert.ok(mainBaseline + desc <= intrusion + 1, '主文字会被齿孔割到');
    console.log(`✓ 文字带位于齿孔安全区(侵入线 y=${intrusion},主字底≈${mainBaseline + desc},小字底=${subBaseline})`);
  }
  console.log(`✓ 裁切${CUT_MODES.length}种/邮戳位${MARK_POS.length}种/外形${SHAPES.length}×内窗${WINDOWS.length}/纸面${PAPERS.length}/背景${BACKDROPS.length}/快门${SHUTTER_STYLES.length}/贴饰${STICKERS.length} 字段合法`);
}

// 6) 模板与整体风格:所有 id 引用可解析,文案非空,默认模板存在
{
  const ref = {
    paper: PAPERS, backdrop: BACKDROPS, shape: SHAPES, window: WINDOWS,
    perf: PERF_STYLES, cut: CUT_MODES, mark: MARK_STYLES, shutter: SHUTTER_STYLES
  };
  const check = (obj, label) => {
    assert.ok(obj.id && obj.name, label + ' 缺 id/name');
    for (const k of Object.keys(ref)) assert.ok(ref[k].some(x => x.id === obj[k]), `${label} ${obj.id} 引用了不存在的 ${k}:${obj[k]}`);
  };
  for (const s of STYLES) check(s, '整体风格');
  for (const t of TEMPLATES) {
    check(t, '模板');
    assert.ok(t.issuer && t.value, '模板文案不能为空: ' + t.id);
    assert.ok(/^#[0-9a-f]{6}$/i.test(t.valueColor), `模板 ${t.id} 面值颜色非法`);
  }
  assert.ok(TEMPLATES.some(t => t.id === DEFAULT_TEMPLATE), '默认模板必须存在');
  console.log(`✓ 模板 ${TEMPLATES.length} 套 + 整体风格 ${STYLES.length} 套,引用全部可解析,默认模板 ${DEFAULT_TEMPLATE} 有效`);
}

// 7) 对焦抛物线:三档清晰度 → 对数空间顶点距离(纯函数,真机对焦精修用它)
{
  const fm = html.match(/function afParabola[\s\S]*?\n}/);
  assert.ok(fm, 'index.html 里找不到 afParabola');
  (0, eval)(fm[0]);
  // 对称峰:顶点应落在峰档(0.8)±10%
  const v1 = afParabola(0.35, 0.8, 1.8, 0.05, 0.10, 0.05);
  assert.ok(Math.abs(v1 / 0.8 - 1) < 0.1, `对称峰顶点偏移过大: ${v1}`);
  // 峰偏左:顶点应落在左半区间 (0.35, 0.8)
  const v2 = afParabola(0.35, 0.8, 1.8, 0.09, 0.10, 0.04);
  assert.ok(v2 > 0.35 && v2 < 0.8, `偏左峰顶点应在 (0.35,0.8): ${v2}`);
  // 不凹(单调升):不可精修
  assert.strictEqual(afParabola(0.35, 0.8, 1.8, 0.02, 0.05, 0.09), 0, '单调升曲线应返回 0');
  // 顶点出界(升势减缓但斜率仍为正,峰在区间右外):不可精修
  assert.strictEqual(afParabola(0.35, 0.8, 1.8, 0.01, 0.02, 0.024), 0, '出界顶点应返回 0');
  console.log(`✓ 对焦抛物线顶点:对称峰=${v1.toFixed(2)} 偏左峰=${v2.toFixed(2)},不凹/出界正确拒精修`);
}

// 8) 定制存档清洗:mergeSettings(纯函数,跨启动恢复定制用)
{
  const fm = html.match(/function mergeSettings[\s\S]*?\n}/);
  assert.ok(fm, 'index.html 里找不到 mergeSettings');
  (0, eval)(fm[0]);
  const base = {
    issuer: '', paper: 'ivory', stampSize: 'm', thin: 0, stickers: [], wear: [], timer: 0, shootMode: 'single',
    zoom: 1, textSel: 'value', markPos: 'random',
    textPos: { value: { dx: 0, dy: 0, rot: 0 }, issuer: { dx: 0, dy: 0, rot: 0 } }
  };
  const refs = { ids: { paper: PAPERS, stampSize: SIZE_PRESETS, markPos: MARK_POS }, lists: { stickers: STICKERS, wear: WEAR }, skip: { timer: 1, shootMode: 1 } };
  const m = mergeSettings({
    issuer: '中国邮政', paper: 'noir', stampSize: 'l', thin: 35, stickers: ['crown', 'ghost'], wear: ['fold', 'nope'],
    timer: 5, shootMode: 'sheet4', zoom: 9, textSel: 'issuer', markPos: 'custom',
    textPos: { value: { dx: 12, dy: -3, rot: 5 }, issuer: { dx: 0, dy: 0, rot: 0 } }
  }, base, refs);
  assert.strictEqual(m.paper, 'noir', '合法选项 id 应保留');
  assert.strictEqual(m.stampSize, 'l', '合法档位 id 应保留');
  assert.strictEqual(m.issuer, '中国邮政', '文案应保留');
  assert.deepStrictEqual(m.stickers, ['crown'], '已下线的贴饰 id 应被剔除');
  assert.deepStrictEqual(m.wear, ['fold'], '已下线的做旧 id 应被剔除');
  assert.strictEqual(m.timer, 0, '定时是一次性状态,不跨启动');
  assert.strictEqual(m.shootMode, 'single', '连拍模式是一次性状态,不跨启动');
  assert.strictEqual(m.zoom, 4, '变焦应夹到 1~4');
  assert.strictEqual(m.textSel, 'issuer');
  assert.strictEqual(m.textPos.value.dx, 12, '文字摆放应保留');
  const bad = mergeSettings({ paper: 'hologram', thin: '35', stampSize: 3, textPos: null, zoom: '2x', textSel: 'zzz' }, base, refs);
  assert.strictEqual(bad.paper, 'ivory', '不存在的选项 id 应回默认');
  assert.strictEqual(bad.stampSize, 'm', '类型/取值不合法的档位应回默认');
  assert.strictEqual(bad.thin, 0, '类型不符的字段应丢弃');
  assert.strictEqual(bad.textPos, base.textPos, 'textPos 结构损坏应回默认');
  assert.strictEqual(bad.zoom, 1, '类型不符的变焦应回默认');
  assert.strictEqual(bad.textSel, 'value', '非法 textSel 应回默认');
  assert.strictEqual(mergeSettings(null, base, refs).issuer, '', '没有存档时原样返回默认值');
  assert.strictEqual(mergeSettings('junk', base, refs).paper, 'ivory', '存档不是对象时原样返回默认值');
  console.log('✓ 定制存档清洗:合法项保留、下线项剔除、一次性状态不跨启动、损坏结构回默认');
}

// 9) 帧流切帧:latestFrame 只取最后一张完整 JPEG(纯函数,原生 MJPEG 帧泵用)
{
  const fb = html.match(/function findBytes[\s\S]*?\n}/), fl = html.match(/function latestFrame[\s\S]*?\n}/), nb = html.match(/var NO_BYTES = [^\n]*;/);
  assert.ok(fb && fl && nb, 'index.html 里找不到 findBytes/latestFrame/NO_BYTES');
  (0, eval)(nb[0]); (0, eval)(fb[0]); (0, eval)(fl[0]);
  const jpeg = (tag) => [0xFF, 0xD8, ...tag, 0xFF, 0xD9];
  const hdr = [0x2D, 0x2D, 0x73]; // "--s":帧间的分节头
  let r = latestFrame(new Uint8Array([...hdr, ...jpeg([1]), ...hdr, ...jpeg([2, 2]), 0xFF, 0xD8, 7]));
  assert.deepStrictEqual([...r.frame], jpeg([2, 2]), '攒了多帧时应只取最后一张完整帧');
  assert.deepStrictEqual([...r.rest], [0xFF, 0xD8, 7], '半帧尾巴要留给下一批拼接');
  r = latestFrame(r.rest);
  assert.strictEqual(r.frame, null, '没有完整帧时返回 null');
  assert.deepStrictEqual([...r.rest], [0xFF, 0xD8, 7], '半帧原样保留');
  r = latestFrame(new Uint8Array([...hdr, ...jpeg([9])]));
  assert.deepStrictEqual([...r.frame], jpeg([9]));
  assert.strictEqual(r.rest.length, 0, '完整帧之后的分节头垃圾应丢弃');
  r = latestFrame(new Uint8Array(0));
  assert.strictEqual(r.frame, null);
  console.log('✓ 帧流切帧:多帧取最新、半帧保留续拼、分节头丢弃');
}

console.log('OK: 9/9 组断言通过');
