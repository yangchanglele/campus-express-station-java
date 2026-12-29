"""Build the one-page A4 landscape index, with clickable references and embedded fonts.

Install PyMuPDF and fonttools, then run python scripts/build_feature_map.py.
No browser, system fonts or network are used.
"""
from pathlib import Path
import hashlib

import pymupdf as pdf

ROOT = Path(__file__).resolve().parents[1]
URL = 'https://github.com/yangchanglele/campus-express-station-java'
FONT = ROOT / 'src/station/assets'
BLACK = (0, 0, 0)
WHITE = (1, 1, 1)
BLUE = (.81, .89, .94)
GREEN = (.82, .91, .89)
CREAM = (.98, .91, .79)
RED = (.95, .85, .85)
# Each branch has three groups. A group's three rows are independent capabilities.
COLUMNS = [
    ('收件与出库', BLUE, [
        ('到站入库', '01', [
            ('单件录入与承运商识别', '按类型和货区占用率选位'),
            ('批量预检，每批最多 50 件', '任一条不通过则整批撤回'),
            ('生成离线二维码贴纸', '打印运单、货位与取件码')]),
        ('查件与核销', '02', [
            ('扫描二维码或输入学号', '尾号重复时核对学生身份'),
            ('本人件与已接单代取件', '同一人每批最多核销 20 件'),
            ('锁内复核费用和取件资格', '出库后释放货位与有效码')]),
        ('异常件处理', '03', [
            ('收件人申请或撤回拒收', '站员核验并办理退回'),
            ('破损件上传凭证并挂起', '处置前禁止直接出库'),
            ('超期满 72 小时可清架', '管理员处理并留存历史')])]),
    ('代取与交接', GREEN, [
        ('定向委托', '04', [
            ('填写受托人和交付要求', '选择是否共享联系电话'),
            ('待接单时隐藏取件码', '受托人确认后才可查码'),
            ('撤销、改派或退回任务', '原取件码随即失效')]),
        ('出库后交接', '05', [
            ('当面交接可核对四位码', '与六位柜台取件码分开'),
            ('放到指定地点需上传照片', '按参与者身份限制查看'),
            ('收件人确认或提出申诉', '管理员处理争议并留痕')]),
        ('公开代取广场', '06', [
            ('公开列表只显示必要信息', '接单前隐藏门牌和运单号'),
            ('多人同时争取同一订单', '通过条件更新确定接单人'),
            ('登记信用变动及关联任务', '低于 60 分不能抢单')])]),
    ('寄件与钱包', CREAM, [
        ('寄件出站', '07', [
            ('学生预约并填写寄件资料', '按目的地与重量估算费用'),
            ('站员验视称重并核定运费', '收款后签发出站单号'),
            ('快递员揽收前允许取消', '退款方式取决于支付渠道')]),
        ('钱包充值', '08', [
            ('按渠道分配唯一应付金额', '默认锁定 5 分钟'),
            ('手机转发通知后核验来源', '只匹配唯一有效待支付单'),
            ('条件更新后按申请额入账', '支持管理员核实后确认')]),
        ('计费与核对', '09', [
            ('入库记录免费时长和费率', '超期按连续 24 小时进位'),
            ('钱包、柜台与支付宝沙箱', '按业务类型登记支付单'),
            ('减免需记录金额及原因', '管理员查看财务明细')])]),
    ('提醒与权限', RED, [
        ('到期邮件', '10', [
            ('定时扫描即将到期和超期件', '默认关闭，可按需启用'),
            ('64 个任务的有界队列', '独立线程在写锁外发信'),
            ('自动任务按包裹与阶段去重', '保留成功、跳过和失败记录')]),
        ('入库短信', '11', [
            ('启用自动发送后', '先提交入库，再联系网关'),
            ('阿里云通道或 HTTP 网关', '批量操作按件处理'),
            ('站员向预留号码催取', '学生查询本人发送记录')]),
        ('身份与访问', '12', [
            ('学生用邮箱注册或找回密码', '连续登录失败触发限制'),
            ('改密后更新账号版本', '旧会话在下次调用时失效'),
            ('按角色限制可用操作', '同时裁剪余额、日志和凭证')])]),
    ('界面与存储', BLUE, [
        ('双端界面', '13', [
            ('Swing 负责桌面交互', '后台任务结束后刷新表格'),
            ('Web 用 HTTP 交换快照', '页面空闲时检查版本'),
            ('移动端调整表格与弹窗', '支持查询、代取和充值')]),
        ('统计与管理', '14', [
            ('展示入库趋势、滞留排行', '查看各货区实际负载'),
            ('管理账号、货位和费率', '支持批量增加货位'),
            ('查询日志与导出 CSV', '由管理员发布全站公告')]),
        ('数据库与验证', '15', [
            ('本地 H2 或共享 MySQL', '19 张表，9 个辅助索引'),
            ('协调行串行化写事务', '连接池最多留 16 条空闲连接'),
            ('303 项核心与 14 项接口断言', '另含四账号 Swing 界面回归')])]),
]


def build():
    doc = pdf.open()
    page = doc.new_page(width=297 * 72 / 25.4, height=210 * 72 / 25.4)
    w, h = page.rect.width, page.rect.height
    fonts = {}
    for key, file in [('reg', 'Regular'), ('bold', 'Bold')]:
        path = str(FONT / ('LXGWWenKai-' + file + '.ttf'))
        fonts[key] = pdf.Font(fontfile=path)
        page.insert_font(fontname=key, fontfile=path)

    def line(a, b, weight=.65):
        page.draw_line(a, b, width=weight, color=BLACK)

    def rect(x, y, width, height, fill=WHITE):
        page.draw_rect((x, y, x + width, y + height), color=BLACK, fill=fill, width=.7)

    def text(s, x, y, width, size=8.45, key='reg', align='left', uri=None):
        font = fonts[key]
        missing = [c for c in s if not font.has_glyph(ord(c))]
        if missing:
            raise ValueError(f'{s} has unembedded glyphs: {missing}')
        tw = font.text_length(s, fontsize=size)
        if tw > width:
            raise ValueError((s, round(tw, 3), width))
        pos = x + (width - tw) * {'center': .5, 'left': 0, 'right': 1}[align]
        page.insert_text((pos, y), s, fontsize=size, fontname=key, color=BLACK)
        if uri:
            page.insert_link({'kind': pdf.LINK_URI, 'from': pdf.Rect(pos, y - size, pos + tw, y + 3), 'uri': uri})

    m, gap = 20, 9.0
    cw = (w - 2*m - 4*gap) / 5
    line((m, 15), (w-m, 15), 1.3)
    text('校园快递驿站包裹管理与代取系统', m, 34, 365, 15.6, 'bold')
    text('功能结构图    /    Java 17    ·    Swing  与  Web    ·    数据库结构第 10 版',
         w-405, 33, 405-m, 9.4, 'reg', 'right')
    line((m, 41), (w-m, 41), .65)
    rect(w/2-125, 50, 250, 24)
    text('共享业务服务    StationService', w/2-125, 66, 250, 11.4, 'bold', 'center',
         URL + '/blob/main/src/station/StationService.java')
    centers = [m+cw/2+i*(cw+gap) for i in range(5)]
    line((w/2, 74), (w/2, 86))
    line((centers[0], 86), (centers[-1], 86))
    top, rh, pitch = 132, 124, 133
    for col, (domain, fill, groups) in enumerate(COLUMNS):
        x, center = m+col*(cw+gap), centers[col]
        line((center, 86), (center, 97))
        rect(x, 97, cw, 24, fill)
        text(domain, x, 113, cw, 11.15, 'bold', 'center')
        line((x+4, 121), (x+4, top+2*pitch+rh/2))
        for r, (title, index, items) in enumerate(groups):
            y, left = top+r*pitch, x+11
            line((x+4, y+rh/2), (left, y+rh/2))
            rect(left, y, cw-11, rh)
            text(title, left+6, y+14, cw-44, 9.75, 'bold')
            text(index, x+cw-23, y+14, 17, 8.5, 'reg', 'right')
            line((left, y+20), (x+cw, y+20), .57)
            for k, (s1, s2) in enumerate(items):
                baseline = y+35+k*33
                page.draw_rect((left+6, baseline-4.5, left+8.5, baseline-2), color=None, fill=BLACK)
                text(s1, left+13, baseline, cw-27)
                text(s2, left+13, baseline+11.6, cw-27)
    line((m, 534), (w-m, 534), .8)
    text('学生', m, 550, 28, 9.5, 'bold')
    text('查件、委托、寄件与充值', m+32, 550, 180, 9.25)
    text('站员', m+244, 550, 26, 9.5, 'bold')
    text('收发、核销、验视与催取', m+276, 550, 190, 9.25)
    text('管理员', m+490, 550, 44, 9.5, 'bold')
    text('兼有站务权限，另管收银、仲裁与系统配置', m+532, 550, 261, 9.25)
    line((m, 558), (w-m, 558), .5)
    links = [('项目仓库', URL), ('六幅链路图', URL + '/tree/main/docs/flows'),
             ('系统设计报告', URL + '/blob/main/docs/system-design-report.pdf'),
             ('在线演示', 'https://campus-express.yangchanglele.workers.dev/express/')]
    for k, (t, url) in enumerate(links):
        text(t, m+85*k, 573, 80, 9.15, 'bold', 'left', url)
    text('个人码自动入账需另行配置手机转发与回调服务。', w-380, 573, 380-m, 8.95, 'reg', 'right')
    doc.set_metadata({'title': '校园快递驿站包裹管理与代取系统 · 功能结构图', 'author': 'Campus Express Station'})
    doc.subset_fonts(fallback=True)
    data = doc.tobytes(garbage=4, deflate=True, no_new_id=True)
    with pdf.open(stream=data, filetype='pdf') as check:
        assert len(check) == 1 and len(check[0].get_links()) == 5
        assert '19 张表' in check[0].get_text()
    for rel in ['docs/feature-map.pdf', 'web-workbench/web/feature-map.pdf']:
        (ROOT / rel).write_bytes(data)
    print('feature-map.pdf', len(data), hashlib.sha256(data).hexdigest())


if __name__ == '__main__':
    build()
