#!/usr/bin/env python3
"""Generate the 1-page A4 Landscape Functional Structure Diagram PDF (feature-map.pdf).

Design constraints (paper-figure-craft):
- Strictly 1 standalone A4 Landscape page (297mm x 210mm)
- Pure white canvas (#FFFFFF), 100% opaque #000000 strokes & text (zero gray text)
- Restrained 4 muted semantic fills, crisp rectangular frames (zero gradients/shadows/pills)
- Surgical 90-degree orthogonal tree connectors (zero crossings, zero rounded corners)
- 100% offline embedded LXGW WenKai Regular & Bold vector fonts
"""
from __future__ import annotations

import base64
import html
import pathlib
import sys
import tempfile
from playwright.sync_api import sync_playwright

REPO = pathlib.Path(__file__).resolve().parent.parent
FONT_REG = REPO / "src" / "station" / "assets" / "LXGWWenKai-Regular.ttf"
FONT_BOLD = REPO / "src" / "station" / "assets" / "LXGWWenKai-Bold.ttf"
OUT_PDF = REPO / "docs" / "feature-map.pdf"
WEB_PDF = REPO / "web-workbench" / "web" / "feature-map.pdf"

# 5 Level-1 Domain Pillars (v1 -> v9 complete functional inventory, balanced semantic line breaks)
PILLARS = [
    {
        "title": "站务入出库与逆向处置",
        "fill": "#DCEAF4",
        "modules": [
            {
                "name": "入库上架与智能选位",
                "tag": "v1 / v5 / v9",
                "items": [
                    "单件入库：LeastLoadedZone\n最小负载选位与快递公司识别",
                    "早高峰批量入库：单事务 ≤50 件\n多行 CSV/TSV 原子校验",
                    "离线二维码货架贴纸\n支持 A4 / 热敏原生打印",
                ],
            },
            {
                "name": "核验出库与扫码合单",
                "tag": "v1 / v4 / v9",
                "items": [
                    "Ctrl+K 极速聚合：支持扫码、\n6 位码、手机尾号 4 位与学号",
                    "扫码合单：一次聚合核销\n本人件与已接单代取件",
                    "同类型原子移库换位\n总额跨天复核防错账",
                ],
            },
            {
                "name": "逆向退件与异常件闭环",
                "tag": "v4",
                "items": [
                    "学生在线申请或撤回拒收\n站员核验退回快递员释位",
                    "破损件拍照挂起（魔数+SHA-256\n存证并阻断直接出库）",
                    "管理员专属 72h 长期滞留件\n清架释位与历史归档",
                ],
            },
        ],
    },
    {
        "title": "安全代取与信用广场",
        "fill": "#FDF3CC",
        "modules": [
            {
                "name": "两阶段定向代取",
                "tag": "v1 / v3",
                "items": [
                    "约定放置地点与交付方式\n支持任务内电话隐私授权",
                    "受托接单前服务端严格隐码\n禁止未接单柜台核销",
                    "撤销、改派或受托退回时\n立即轮换 6 位取件码",
                ],
            },
            {
                "name": "最后一公里交接留证",
                "tag": "v3",
                "items": [
                    "当面交接：出库自动签发\n仅收件人可见 4 位交接码",
                    "指定地点：强制上传现场照片\n魔数防伪与 SHA-256 存证",
                    "四方 RBAC 隔离读图\n支持看图签收与站方仲裁",
                ],
            },
            {
                "name": "公开代取广场与信用分",
                "tag": "v5",
                "items": [
                    "隐私最小化：抢单前隐去\n运单号、学号与精确门牌",
                    "行锁并发抢单：10 线程实测\n严格 1 人胜出自动转代取",
                    "不可篡改信用流水（基准 100\n按时+3、反悔-2、<60 禁抢）",
                ],
            },
        ],
    },
    {
        "title": "学生寄件与钱包收银",
        "fill": "#E4F2E8",
        "modules": [
            {
                "name": "学生在线寄件出站",
                "tag": "v6",
                "items": [
                    "在线预约下单（目的省、快递\n品名重量与可选保价）",
                    "柜台强制开箱验视违禁品\n按阶梯运费策略实称核价",
                    "纯 JDK 离线 100×150mm\n热敏二维码电子面单",
                    "快递揽收核销；未揽收取消\n自动原路退回校园余额",
                ],
            },
            {
                "name": "校园钱包与自动核验收银",
                "tag": "v6 / v8 / v10",
                "items": [
                    "个人支付宝/微信实码上传\n支持 ¥0.01 防撞单与重置保留",
                    "2 秒轮询 + 异步邮件 1 秒放行\n快捷指令 Webhook 429 频控",
                    "纯 JDK 支付宝沙箱 RSA2 网关\n不可篡改流水与柜台人工兜底",
                ],
            },
            {
                "name": "超期计费与财务对账",
                "tag": "v1 / v6",
                "items": [
                    "24h 阶梯超期费与封顶装饰器\n入库固化费率快照",
                    "余额 / 微信 / 支付宝 / 一卡通\n与现金多渠道收款登记",
                    "管理员专属收银与超期减免\n站员与财务台账彻底隔离",
                ],
            },
        ],
    },
    {
        "title": "多渠道触达与账号认证",
        "fill": "#F9E3E3",
        "modules": [
            {
                "name": "多通道收件人手机短信",
                "tag": "v7",
                "items": [
                    "单件与批量入库提交后\n锁外自动触发取件码短信",
                    "阿里云号码认证 SendSmsVerifyCode\n免执照纯 JDK 真发任意 11 位手机",
                    "HTTP / Spug Webhook 推送\n未配凭据安全记 SKIPPED 不阻断",
                    "学生按学号严格隔离短信记录\n预警页支持多选批量短信催取",
                ],
            },
            {
                "name": "QQ 邮箱异步提醒",
                "tag": "v2 / v9",
                "items": [
                    "纯 JDK SSLSocket 直连\nsmtp.qq.com:465 发双视图信",
                    "64 容量 wait()/notifyAll()\n有界管程异步发送队列",
                    "定时扫描与勾选批量催取\ndedupe_key 幂等防骚扰",
                ],
            },
            {
                "name": "身份认证与权限隔离",
                "tag": "v1–v10",
                "items": [
                    "站员最小权限与余额/日志脱敏\n收银/仲裁/公告/退款分级控权",
                    "PBKDF2 60 万轮 + 5 错防爆破\n跨终端 pw_version 即时吊销",
                    "CSP / Referrer / 零 URL Token\nQQ 邮箱验证码自助注册与找回",
                ],
            },
        ],
    },
    {
        "title": "运营看板与系统底座",
        "fill": "#DCEAF4",
        "modules": [
            {
                "name": "统计分析与基础维护",
                "tag": "v1 / v2",
                "items": [
                    "三联统计图：入库趋势\n滞留排行与货区负载率",
                    "货架分区批量增位与启停\n快件类型与阶梯费率维护",
                    "学生/站员统一账号管理\n公告、操作日志与 CSV 导出",
                ],
            },
            {
                "name": "双端界面与移动端适配",
                "tag": "v1–v10",
                "items": [
                    "Swing 桌面端（FlatLaf）\nSwingWorker 异步与批量催取",
                    "Web 三模块 + 纯 JDK GZIP\n15s 版本号同步与 iPhone 适配",
                    "纯 JDK ISO/IEC 18004 矢量\n二维码生成与扫码枪接入",
                ],
            },
            {
                "name": "双引擎连接池与复合索引",
                "tag": "v1–v10",
                "items": [
                    "纯 JDK 连接池（实测 6.43×）\nH2（CHECKPOINT）与 MySQL 8.0",
                    "v1→v10 无损迁移（18 表、6 处\n可空唯一列、9 组索引 3.39×）",
                    "station_lock 行锁串行写与\n30s 过期单清理 + HTTP 集成测",
                ],
            },
        ],
    },
]


def esc(s: str) -> str:
    return html.escape(s, quote=True)


def build_svg() -> str:
    # Coordinate system in mm: 297 x 210
    W, H = 297.0, 210.0
    margin_x = 7.0
    col_gap = 3.2
    n_cols = len(PILLARS)
    col_w = (W - 2 * margin_x - (n_cols - 1) * col_gap) / n_cols  # 54.04 mm

    parts: list[str] = []
    parts.append(
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}mm" height="{H}mm" '
        f'viewBox="0 0 {W} {H}" shape-rendering="geometricPrecision">'
    )
    # Pure white background
    parts.append(f'<rect x="0" y="0" width="{W}" height="{H}" fill="#FFFFFF"/>')

    # --- Header Bar (pure black typography + crisp double/single academic rule) ---
    parts.append(f'<line x1="{margin_x}" y1="7.2" x2="{W - margin_x}" y2="7.2" stroke="#000000" stroke-width="0.65"/>')
    parts.append(
        f'<text x="{margin_x}" y="14.2" font-family="WenKai" font-weight="700" font-size="5.3" fill="#000000">'
        f'校园快递驿站管理系统 · 当前功能结构图</text>'
    )
    parts.append(
        f'<text x="{W - margin_x}" y="13.8" text-anchor="end" font-family="WenKai" font-weight="400" font-size="2.85" fill="#000000">'
        f'基线 v10（18 表 · 9 组索引 · 26 record · 纯 JDK 连接池 · 跨终端改密同步）  |  Java 17 双端  |  303+14 项断言全绿</text>'
    )
    parts.append(f'<line x1="{margin_x}" y1="16.8" x2="{W - margin_x}" y2="16.8" stroke="#000000" stroke-width="0.32"/>')

    # --- Level 0: Root System Box ---
    root_w = 136.0
    root_h = 9.2
    root_x = (W - root_w) / 2.0
    root_y = 20.6
    parts.append(
        f'<rect x="{root_x:.2f}" y="{root_y:.2f}" width="{root_w:.2f}" height="{root_h:.2f}" '
        f'fill="#DCEAF4" stroke="#000000" stroke-width="0.45"/>'
    )
    parts.append(
        f'<text x="{W / 2.0:.2f}" y="{root_y + 6.0:.2f}" text-anchor="middle" '
        f'font-family="WenKai" font-weight="700" font-size="3.9" fill="#000000">'
        f'校园快递驿站管理系统（共享 StationService 业务内核）</text>'
    )

    # --- Orthogonal Bus from Root to 5 Level-1 Pillars ---
    bus_y = 33.8
    l1_y = 37.8
    l1_h = 8.4
    col_centers = [margin_x + i * (col_w + col_gap) + col_w / 2.0 for i in range(n_cols)]

    # Vertical stem down from root center to bus
    parts.append(
        f'<path d="M {W / 2.0:.2f} {root_y + root_h:.2f} L {W / 2.0:.2f} {bus_y:.2f}" '
        f'fill="none" stroke="#000000" stroke-width="0.38" stroke-linecap="square"/>'
    )
    # Horizontal trunk across all 5 column centers
    parts.append(
        f'<path d="M {col_centers[0]:.2f} {bus_y:.2f} L {col_centers[-1]:.2f} {bus_y:.2f}" '
        f'fill="none" stroke="#000000" stroke-width="0.38" stroke-linecap="square"/>'
    )

    # --- 5 Columns: Level-1 Pillar + Orthogonal Spine + 3 Level-2 Module Cards ---
    spine_offset = 2.0  # Left orthogonal tree spine inside each column
    card_indent = 4.6   # Cards sit cleanly right of spine
    card_w = col_w - card_indent
    mod_area_top = l1_y + l1_h + 3.4   # 49.6 mm
    mod_area_bottom = 186.5            # 136.9 mm usable vertical space for 3 modules
    mod_gap = 3.2

    for i, pillar in enumerate(PILLARS):
        cx = margin_x + i * (col_w + col_gap)
        mid_x = col_centers[i]

        # Drop from bus to Level-1 header
        parts.append(
            f'<path d="M {mid_x:.2f} {bus_y:.2f} L {mid_x:.2f} {l1_y:.2f}" '
            f'fill="none" stroke="#000000" stroke-width="0.38" stroke-linecap="square"/>'
        )

        # Level-1 Pillar Header Box
        parts.append(
            f'<rect x="{cx:.2f}" y="{l1_y:.2f}" width="{col_w:.2f}" height="{l1_h:.2f}" '
            f'fill="{pillar["fill"]}" stroke="#000000" stroke-width="0.42"/>'
        )
        parts.append(
            f'<text x="{mid_x:.2f}" y="{l1_y + 5.5:.2f}" text-anchor="middle" '
            f'font-family="WenKai" font-weight="700" font-size="3.65" fill="#000000">'
            f'{esc(pillar["title"])}</text>'
        )

        # Compute exact proportional heights for the 3 Level-2 module cards based on item count
        mods = pillar["modules"]
        weights = [len(m["items"]) + 1.55 for m in mods]
        total_w = sum(weights)
        usable_h = (mod_area_bottom - mod_area_top) - mod_gap * (len(mods) - 1)
        card_heights = [usable_h * (w / total_w) for w in weights]

        # Orthogonal vertical spine dropping from bottom-left of Level-1 box to last module mid-height
        spine_x = cx + spine_offset
        cur_y = mod_area_top
        mids_y = []
        for h in card_heights:
            mids_y.append(cur_y + h / 2.0)
            cur_y += h + mod_gap

        parts.append(
            f'<path d="M {spine_x:.2f} {l1_y + l1_h:.2f} L {spine_x:.2f} {mids_y[-1]:.2f}" '
            f'fill="none" stroke="#000000" stroke-width="0.35" stroke-linecap="square"/>'
        )

        cur_y = mod_area_top
        for m_idx, (mod, ch) in enumerate(zip(mods, card_heights)):
            card_x = cx + card_indent
            my = mids_y[m_idx]

            # Orthogonal horizontal branch from spine to card left edge
            parts.append(
                f'<path d="M {spine_x:.2f} {my:.2f} L {card_x:.2f} {my:.2f}" '
                f'fill="none" stroke="#000000" stroke-width="0.35" stroke-linecap="square"/>'
            )

            # Card outer border (pure white fill, crisp pure black stroke)
            parts.append(
                f'<rect x="{card_x:.2f}" y="{cur_y:.2f}" width="{card_w:.2f}" height="{ch:.2f}" '
                f'fill="#FFFFFF" stroke="#000000" stroke-width="0.32"/>'
            )

            # Card header band (subtle top divider line, NO saturated fill)
            head_h = 7.4
            parts.append(
                f'<line x1="{card_x:.2f}" y1="{cur_y + head_h:.2f}" '
                f'x2="{card_x + card_w:.2f}" y2="{cur_y + head_h:.2f}" '
                f'stroke="#000000" stroke-width="0.24"/>'
            )
            parts.append(
                f'<text x="{card_x + 2.0:.2f}" y="{cur_y + 5.0:.2f}" '
                f'font-family="WenKai" font-weight="700" font-size="3.1" fill="#000000">'
                f'{esc(mod["name"])}</text>'
            )
            parts.append(
                f'<text x="{card_x + card_w - 1.8:.2f}" y="{cur_y + 4.9:.2f}" text-anchor="end" '
                f'font-family="WenKai" font-weight="400" font-size="2.35" fill="#000000">'
                f'{esc(mod["tag"])}</text>'
            )

            # Feature items inside card (clean hyphen-free aligned rows, pure #000000)
            body_top = cur_y + head_h + 2.2
            body_h = ch - head_h - 3.6
            n_items = len(mod["items"])
            row_step = body_h / n_items
            for r_idx, raw_text in enumerate(mod["items"]):
                lines = raw_text.split("\n") if "\n" in raw_text else wrap_cjk(raw_text, max_units=17.2)
                row_center_y = body_top + (r_idx + 0.5) * row_step
                # Small square tick mark (architectural, not a round bullet dot!)
                tick_y = row_center_y - (1.8 if len(lines) == 2 else 0.7)
                parts.append(
                    f'<rect x="{card_x + 2.0:.2f}" y="{tick_y:.2f}" width="0.95" height="0.95" fill="#000000"/>'
                )
                if len(lines) == 1:
                    parts.append(
                        f'<text x="{card_x + 3.9:.2f}" y="{row_center_y + 0.75:.2f}" '
                        f'font-family="WenKai" font-weight="400" font-size="2.65" fill="#000000">'
                        f'{esc(lines[0])}</text>'
                    )
                else:
                    parts.append(
                        f'<text x="{card_x + 3.9:.2f}" y="{row_center_y - 0.65:.2f}" '
                        f'font-family="WenKai" font-weight="400" font-size="2.6" fill="#000000">'
                        f'{esc(lines[0])}</text>'
                    )
                    parts.append(
                        f'<text x="{card_x + 3.9:.2f}" y="{row_center_y + 2.55:.2f}" '
                        f'font-family="WenKai" font-weight="400" font-size="2.6" fill="#000000">'
                        f'{esc(lines[1])}</text>'
                    )

            cur_y += ch + mod_gap

    # --- Bottom Role Matrix & Reference Footer (y = 190.5 -> 203.0 mm) ---
    foot_y = 190.2
    parts.append(
        f'<rect x="{margin_x}" y="{foot_y}" width="{W - 2 * margin_x}" height="12.6" '
        f'fill="#FFFFFF" stroke="#000000" stroke-width="0.35"/>'
    )
    parts.append(
        f'<text x="{margin_x + 2.4}" y="{foot_y + 4.7}" font-family="WenKai" font-weight="700" font-size="2.85" fill="#000000">'
        f'角色分工速览：</text>'
    )
    parts.append(
        f'<text x="{margin_x + 22.8}" y="{foot_y + 4.7}" font-family="WenKai" font-weight="400" font-size="2.75" fill="#000000">'
        f'管理员（全站台账 · 收银/退款 · 纠纷仲裁 · 全站公告 · 邮箱/支付/短信网关）   |   '
        f'站员（入出库核销 · 寄件验视揽收 · 破损/退件 · 定向通知与模板催取）</text>'
    )
    parts.append(
        f'<line x1="{margin_x}" y1="{foot_y + 6.4}" x2="{W - margin_x}" y2="{foot_y + 6.4}" '
        f'stroke="#000000" stroke-width="0.22"/>'
    )
    parts.append(
        f'<text x="{margin_x + 2.4}" y="{foot_y + 10.6}" font-family="WenKai" font-weight="700" font-size="2.85" fill="#000000">'
        f'学生端与入口：</text>'
    )
    parts.append(
        f'<text x="{margin_x + 22.8}" y="{foot_y + 10.6}" font-family="WenKai" font-weight="400" font-size="2.75" fill="#000000">'
        f'学生（电子取件码/二维码 · 定向与公开广场代取 · 拍照留证签收 · 在线寄件 · 校园钱包 · 短信发送记录）</text>'
    )
    parts.append(
        f'<text x="{W - margin_x - 2.4}" y="{foot_y + 10.6}" text-anchor="end" font-family="WenKai" font-weight="700" font-size="2.7" fill="#000000">'
        f'在线演示：https://39.107.82.193/express/</text>'
    )

    parts.append("</svg>")
    return "\n".join(parts)


def char_unit(ch: str) -> float:
    if ord(ch) < 128:
        return 0.56
    if ch in "，。、：；（）【】·":
        return 0.78
    return 1.0


def wrap_cjk(text: str, max_units: float) -> list[str]:
    total = sum(char_unit(c) for c in text)
    if total <= max_units:
        return [text]
    # Pick balanced split near punctuation or max_units
    acc = 0.0
    best_idx = 0
    punct_idx = 0
    for idx, ch in enumerate(text):
        acc += char_unit(ch)
        if acc <= max_units:
            best_idx = idx + 1
            if ch in "，、：；）· /":
                punct_idx = idx + 1
        else:
            break
    split_at = punct_idx if punct_idx >= max(6, int(best_idx * 0.62)) else best_idx
    first = text[:split_at].rstrip()
    second = text[split_at:].lstrip()
    if not second:
        return [first]
    return [first, second]


def render_pdf(out_paths: list[pathlib.Path]) -> None:
    if not FONT_REG.is_file() or not FONT_BOLD.is_file():
        raise FileNotFoundError(f"Offline LXGW WenKai fonts missing under {FONT_REG.parent}")

    reg_b64 = base64.b64encode(FONT_REG.read_bytes()).decode("ascii")
    bold_b64 = base64.b64encode(FONT_BOLD.read_bytes()).decode("ascii")
    svg_markup = build_svg()

    doc_html = f"""<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<style>
  @font-face {{
    font-family: 'WenKai';
    src: url(data:font/ttf;base64,{reg_b64}) format('truetype');
    font-weight: 400;
    font-style: normal;
  }}
  @font-face {{
    font-family: 'WenKai';
    src: url(data:font/ttf;base64,{bold_b64}) format('truetype');
    font-weight: 700;
    font-style: normal;
  }}
  @page {{
    size: 297mm 210mm;
    margin: 0;
  }}
  html, body {{
    margin: 0;
    padding: 0;
    width: 297mm;
    height: 210mm;
    overflow: hidden;
    background: #FFFFFF;
  }}
  svg {{
    display: block;
    width: 297mm;
    height: 210mm;
  }}
</style>
</head>
<body>
{svg_markup}
</body>
</html>
"""

    with tempfile.TemporaryDirectory() as td:
        html_path = pathlib.Path(td) / "feature_map.html"
        html_path.write_text(doc_html, encoding="utf-8")
        with sync_playwright() as p:
            browser = p.chromium.launch(headless=True)
            page = browser.new_page(viewport={"width": 1400, "height": 990})
            page.goto(html_path.as_uri(), wait_until="networkidle")
            page.evaluate("() => document.fonts.ready")
            pdf_bytes = page.pdf(
                width="297mm",
                height="210mm",
                print_background=True,
                margin={"top": "0mm", "right": "0mm", "bottom": "0mm", "left": "0mm"},
                prefer_css_page_size=True,
            )
            browser.close()

    for target in out_paths:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(pdf_bytes)
        print(f"Wrote {target} ({len(pdf_bytes):,} bytes)")


def main() -> None:
    targets = [OUT_PDF, WEB_PDF]
    if len(sys.argv) > 1:
        targets = [pathlib.Path(a) for a in sys.argv[1:]]
    render_pdf(targets)


if __name__ == "__main__":
    main()
