"""Draw the software diagrams in mm. Inputs are the names and contracts in src/ and web-workbench/.
Usage: python scripts/draw_flows.py --kit <paper-figure-craft>/scripts --out build/flows
The accompanying source SVGs can also be edited independently of the drawing toolkit.
"""
from __future__ import annotations
from pathlib import Path
import argparse, os, sys, json, hashlib
import matplotlib as mpl
mpl.use("Agg")
from matplotlib import pyplot as plt
from matplotlib.patches import Rectangle, Circle, Ellipse, Arc, Polygon
from matplotlib.lines import Line2D
import pymupdf
from PIL import Image
P=argparse.ArgumentParser(description=__doc__)
P.add_argument('--kit',type=Path,required=True)
P.add_argument('--out',type=Path,default=Path('build/flows'))
P.add_argument('--only',nargs='*')
opts=P.parse_args()
sys.path.insert(0,str(opts.kit.resolve()))
import figure_core as kit
from audit_figure import audit

os.environ.setdefault("SOURCE_DATE_EPOCH","1798502400")
OUT=opts.out.resolve()
OUT.mkdir(parents=True,exist_ok=True)
BLUE='#C6E1EC'
GREEN='#CBE6E0'
ORANGE='#FAE0C8'
RED='#F0D1D4'
BLACK='#000000'
WHITE='#FFFFFF'
W=168
FS=8.3
SOURCES=Path(__file__).resolve().parents[1]
roles={BLUE:'界面接入',GREEN:'业务处理',ORANGE:'持久数据',RED:'拦截异常'}
def start(h,refs):
    global fig,ax,H,colors
    H=h
    colors=set()
    fig,ax=kit.canvas(W,h,FS,status='软件实现示意，依据列出的 Java 与 JavaScript 源码')
    fig.set_dpi(200)
    fig._paper_layout['sources']={ref:hashlib.sha256((SOURCES/ref).read_bytes()).hexdigest() for ref in refs}
    fig._paper_layout['placed_mm']=W
def txt(x,y,t,b=False,size=FS,w=None,owner=None,ha='center'):
    return kit.label(ax,x,y,t,size_pt=size,bold=b,slot_mm=w,owner=owner,ha=ha,zorder=10)
def rule(x1,y1,x2,y2,lw=.72,z=4):
    ax.add_line(Line2D([x1,x2],[y1,y2],color=BLACK,lw=lw,zorder=z,solid_capstyle='butt',solid_joinstyle='miter'))
def rect(x,y,w,h,fc='none',ec=BLACK,lw=.72,z=4):
    ax.add_patch(Rectangle((x,y),w,h,facecolor=fc,edgecolor=ec,lw=lw,joinstyle='miter',zorder=z))
def arr(*pts,tip=True,kind='forward',meaning=None):
    kit.connector(ax,pts,role=kind,lw=.83,arrow=tip,semantic=meaning,zorder=5)
def down(x,y1,y2):arr((x,y1),(x,y2))
def across(x1,x2,y):arr((x1,y),(x2,y))
def fork(x,y,ends,ym,y2):
    arr((x,y),(x,ym),tip=False)
    for dest in ends:
        if x==dest:down(x,ym,y2)
        else:arr((x,ym),(dest,ym),(dest,y2))
    kit.junction(ax,x,ym,radius=.49,halo_color=BLACK)
def dot(x,y):kit.junction(ax,x,y,radius=.48,halo_color=BLACK)
def glyph(x,y,kind):
    """Small orthographic symbols for the actual device, queue or data store."""
    def r(a,b,c,d):rect(x+a,y+b,c,d,ec=BLACK,lw=.64,z=7)
    def l(a,b,c,d):rule(x+a,y+b,x+c,y+d,.66,7)
    if kind=="display":
        r(-3.85,-3.2,7.7,5.2);l(0,2,0,3.4);l(-2.3,3.4,2.3,3.4);l(-3.8,-1.9,3.8,-1.9)
        l(-2.85,-.55,-.4,-.55);l(-2.85,.65,1.85,.65)
    elif kind=='browser':
        r(-4,-3,8,6.2);l(-4,-1.35,4,-1.35)
        for i in range(3):l(-3.3+i*.96,-2.15,-2.84+i*.96,-2.15)
        l(-1.4,-1.35,-1.4,3.2);l(-.5,-.05,3,-.05);l(-.5,1.15,1.95,1.15)
    elif kind=='mail':
        r(-4,-2.8,8,5.6);l(-4,-2.8,0,.58);l(0,.58,4,-2.8);l(-4,2.8,-.8,-.12);l(4,2.8,.8,-.12)
    elif kind=='phone':
        r(-2.2,-3.85,4.4,7.7);l(-.7,-2.96,.7,-2.96);l(-2.2,2.4,2.2,2.4);l(-.38,3.15,.38,3.15)
        for a in [-1.38,-.44,.5]:l(a,-.9,a+.44,-.9)
        l(-1.38,.1,1.3,.1);l(-1.38,1,.72,1)
    elif kind=='db':
        ax.add_patch(Ellipse((x,y-2.35),7.2,2.2,fc=WHITE,ec=BLACK,lw=.64,zorder=7))
        for i in [-.75,.9,2.45]:
            ax.add_patch(Arc((x,y+i),7.2,2.2,theta1=0,theta2=180,ec=BLACK,lw=.64,zorder=7))
        for a in [-3.6,3.6]:l(a,-2.35,a,2.45)
    elif kind=='list':
        r(-3.3,-3.65,6.6,7.3)
        for row in [-2.1,0,2.1]:l(-2.36,row,-1.6,row);l(-.85,row,2.38,row)
    elif kind=='queue':
        for a in [-3.7,-1.02,1.66]: r(a,-1.7,2.04,3.4)
        l(-4.15,-2.55,4.15,-2.55);l(-4.15,2.55,4.15,2.55)
    elif kind=='lock':
        r(-2.95,-.45,5.9,4.2)
        ax.add_patch(Arc((x,y-1.4),3.9,4.4,theta1=180,theta2=360,ec=BLACK,lw=.72,zorder=7))
        l(-1.95,-1.4,-1.95,-.45);l(1.95,-1.4,1.95,-.45);l(0,.85,0,2.45)
    elif kind=='parcel':
        r(-3.45,-3.1,6.9,6.2);l(-3.45,-1.8,3.45,-1.8);r(-.78,-3.1,1.56,2.4);l(-2.48,2.02,-.3,2.02)
    elif kind=='wallet':
        r(-3.9,-2.8,7.8,5.8);r(.5,-.8,3.4,2.15);l(1.28,.27,1.98,.27);l(-3.9,-1.45,3.9,-1.45)
def block(cx,y,w,h,title,*body,c=GREEN,icon=None,heading=9.1,bodypt=FS):
    colors.add(c)
    x=cx-w/2
    hhead=6.2 if body else h
    # A single outline at full weight above both fills.
    rect(x,y,w,h,WHITE,'none',0,2.8);rect(x,y,w,hhead,c,'none',0,3.2)
    rect(x,y,w,h,z=3.95)
    if body:rule(x,y+hhead,x+w,y+hhead)
    txt(cx,y+hhead/2+.02,title,True,heading,w-2.4,title)
    if icon:
        glyph(x+7.0,y+(hhead+h)/2,icon)
        rule(x+13.8,y+hhead+1.45,x+13.8,y+h-1.45,.47)
    textw=w-(14 if icon else 0)
    for j,t in enumerate(body):
        ty=y+(hhead+h)/2+(j-(len(body)-1)/2)*min(4.65,(h-hhead-1.1)/len(body))
        txt(cx+(7 if icon else 0),ty,t,False,bodypt,textw-2.6,title)
    fig._paper_layout['nodes'].append(dict(id=title,bbox_mm=[x,y,x+w,y+h]))
def decision(x,y,w,h,t):
    kit.diamond_decision(ax,x,y,w,h,t,fill=WHITE,lw=.72,size_pt=8.6,bold=True)
def finish(name,labels=None):
    palette=roles.copy()
    if labels:palette.update(labels)
    active=[c for c in palette if c in colors]
    step=34 if len(active)==4 else 39
    for j,c in enumerate(active):
        x=84+(j-(len(active)-1)/2)*step
        rect(x-9.5,H-6.0,5.8,3.5,c,lw=.65)
        txt(x-1.7,H-4.25,palette[c],size=8.1,ha='left')
    dest=OUT/name
    res=kit.export(fig,dest,preview=False,dpi=600)
    plt.close(fig)
    rep=audit(dest.with_suffix('.pdf'),Path(res['layout']),black=True,placed_width_mm=W,preview_dpi=350,grayscale_preview=True)
    dest.with_suffix('.audit.json').write_text(json.dumps(rep,ensure_ascii=False,indent=2),encoding='utf-8')
    pdf=pymupdf.open(dest.with_suffix('.pdf'))
    page=pdf[0]
    svg=page.get_svg_image(text_as_path=True)
    dest.with_suffix('.web.svg').write_text(svg,encoding='utf-8')
    page.get_pixmap(dpi=166).save(str(dest.with_name(name+'_readme.png')))
    print(name,len(fig._paper_layout['routes']),rep['effective_glyph_pt'],rep['failures'],flush=True)
    return not rep['failures']
def src(*names):return ['src/station/'+s+'.java' for s in names]
WEB='web-workbench/src/station/WebServer.java'
APP='web-workbench/web/app.js'
def architecture():
    start(110,src('StationFrame','StationService','Db','LeastLoadedZone','StationMappers')+[WEB,APP])
    block(42,1,78,16.5,'Swing 桌面端','StationFrame 组织表单','SwingWorker 在后台调用服务',c=BLUE,icon='display')
    block(126,1,78,16.5,'Web 浏览器','app.js 发送带凭证的请求','WebServer 解析路由和参数',c=BLUE,icon='browser')
    for x in (42,126):down(x,17.5,24)
    block(84,24,162,13,'StationService  业务入口','核对会话、口令版本和角色权限，按业务调用策略或访问数据库')
    for x in (28,84,140):down(x,37,44)
    block(28,44,50,18,'写入事务','读已提交','锁定 station_lock 中 id = 1 的行')
    block(84,44,50,18,'内存策略','按占用率选位','按时间或重量计算费用')
    block(140,44,50,18,'查询事务','可重复读','按角色筛选快照字段')
    for x in (28,140):down(x,62,71)
    txt(84,66.4,'策略只做计算，不直接访问数据库',size=7.95)
    block(84,71,162,12.5,'Db / Sql  数据访问','JDBC 借用连接，写入时统一提交或回滚，读取时由 StationMappers 组装记录',c=ORANGE)
    for x in (42,126):down(x,83.5,90)
    txt(84,86.6,'每个实例选择一种数据源',size=8.0)
    block(42,90,78,11.5,'本地 H2','两端默认各用一份文件库',c=ORANGE)
    block(126,90,78,11.5,'远程 MySQL','两端连接同一库时共享业务数据',c=ORANGE)
    return finish('architecture')
def reminders():
    start(119,src('StationService','ExpiryReminderEngine','QqSmtpTransport','MultiChannelSmsGateway','MailConfig','SmsConfig')+[WEB])
    for cx,head,body in [(20.5,'定时巡检','已启用自动提醒'),(62,'手动发送','单件或批量'),(106,'入库成功','启用入库短信'),(147.5,'人工催取','单件或批量')]:
        block(cx,1,35,12.5,head,body,c=BLUE)
        down(cx,13.5,20)
    block(41.25,20,76.5,17.6,'筛选待提醒包裹','自动扫描按包裹和阶段查成功记录','人工重发可再次投递')
    block(126.75,20,76.5,17.6,'短信发送准备','入库事务先提交，再读取收件人号码','批量催取逐件检查权限和包裹状态')
    for x in (41.25,126.75):down(x,37.6,44.1)
    block(41.25,44.1,76.5,17.6,'ReminderQueue  有界队列','最多容纳 64 个任务，满时等待','单个 DispatcherThread 消费',icon='queue')
    block(126.75,44.1,76.5,17.6,'MultiChannelSmsGateway','按配置选择一个通道','在业务写锁外逐件调用',icon='phone')
    for x in (41.25,126.75):down(x,61.7,68.2)
    block(41.25,68.2,76.5,17.6,'QQ 邮箱服务器','QqSmtpTransport','默认 SMTPS 端口 465',c=BLUE,icon='mail')
    block(126.75,68.2,76.5,17.6,'短信服务端','阿里云号码认证或传统短信','也可接入 HTTP 网关',c=BLUE,icon='browser')
    for x in (41.25,126.75):down(x,85.8,92.3)
    block(41.25,92.3,76.5,17.6,'email_reminders','记录投递结果','成功的自动任务写入去重键',c=ORANGE,icon='db')
    block(126.75,92.3,76.5,17.6,'sms_logs','记录通道和处理结果','发送失败不撤销已提交的入库',c=ORANGE,icon='db')
    return finish('reminders',{BLUE:'入口或网关',GREEN:'发送处理',ORANGE:'结果台账'})
def recharge():
    start(131,src('StationService','PersonalPayConfig','Models')+[WEB,APP])
    block(84,1,162,17,'学生提交个人码充值申请  /  createRechargeOrder','创建 PENDING 订单，分配同一渠道内唯一的应付金额，默认保留 5 分钟','收银台展示二维码和应付金额，学生按显示金额完成付款',icon='wallet',c=ORANGE)
    for x in (27,84,141):down(x,18,25)
    # Either active state permits the recipient to cancel or the delegate to decline.
    arr((27,21.5),(84,21.5),tip=False)
    dot(27,21.5);dot(84,21.5)
    block(27,25,48,17,'Web 收银台','每 2 秒查询一次支付状态','关闭弹窗后停止轮询',c=BLUE)
    block(84,25,48,17,'收款设备转发通知','手机按预设规则转发','POST 送达回调接口',c=BLUE)
    block(141,25,48,17,'备用邮件确认','启用后异步发送签名链接','站长自行核对实际到账',c=BLUE)
    for x in (27,84,141):down(x,42,49)
    block(27,49,48,17,'查询处理','逾期可取消订单并释放占位','查询本身不增加余额')
    block(84,49,48,17,'自动核验','验证令牌或签名，解析通知','清理过期单，匹配渠道和金额')
    block(141,49,48,17,'人工核准','GET 预览，POST 确认','校验链接签名和订单状态')
    down(84,66,73)
    decision(84,81,45,16,'唯一命中？')
    arr((61.5,81),(51,81))
    txt(56,77.7,'否',size=8.35)
    down(84,89,99)
    txt(88.9,93.8,'是',size=8.35)
    block(27,72.5,48,17,'停止自动入账','没有匹配或候选不唯一','返回错误，需人工查账',c=RED)
    down(141,66,99)
    txt(144.1,80.8,'核准',size=8.2,ha='left')
    block(84,99,162,22.5,'确认充值  /  settlePendingPaymentInTx','仅待付单可更新为 PAID，同时清空 live_payable_key','按申请金额增加余额，写入钱包流水、站内通知和操作日志','同一事务内提交，任何一步写入失败则回滚',icon='db',c=ORANGE)
    return finish('recharge',{BLUE:'外部交互',GREEN:'业务核验',ORANGE:'订单账务',RED:'停止入账'})
def clients():
    start(115,src('StationFrame','StationDialogs','StationTable','StationStyle','StationService','Models')+[WEB,APP,'web-workbench/web/js/core.js','web-workbench/web/js/charts.js'])
    block(42,1,78,17.5,'Swing  桌面工作台','FlatLaf 外观，StationFrame 主窗体','StationDialogs 校验表单',icon='display',c=BLUE)
    block(126,1,78,17.5,'Web  浏览器工作台','HTML 和 CSS 组织布局','原生 JavaScript 处理交互',icon='browser',c=BLUE)
    for x in (42,126):down(x,18.5,25)
    block(42,25,78,17.5,'SwingWorker  执行任务','事件线程检查 busy，拦截重复提交','后台执行业务，done() 切回事件线程')
    block(126,25,78,17.5,'HTTP  请求分派','fetch 携带会话凭证，WebServer 解析请求','WebJson 负责 JSON 转换')
    for x in (42,126):down(x,42.5,49)
    block(84,49,162,16.5,'StationService.load  按角色生成快照','管理员、站员、学生各有可见范围。站员看不到钱包流水和支付记录','Snapshot 封装 16 组列表及取样时间，两个客户端分别读取')
    for x in (42,126):down(x,65.5,72)
    block(42,72,78,17.5,'桌面组件刷新','StationTable 负责检索和排序','AnalyticsPanel 绘制统计图',c=BLUE)
    block(126,72,78,17.5,'浏览器局部状态','indexSnapshot 建立索引，renderShell 渲染','core.js 提供工具，charts.js 绘制图表',c=BLUE)
    for x in (42,126):down(x,89.5,96)
    block(42,96,78,10.2,'管理员 11 页  /  站员 10 页  /  学生 6 页',c=BLUE,heading=8.35)
    block(126,96,78,10.2,'页面可见且空闲、无弹窗时每 15 秒检查版本',c=BLUE,heading=8.35)
    return finish('clients',{BLUE:'界面组件',GREEN:'服务调用'})
def delegation():
    start(112,src('StationService','Models','StationFrame'))
    block(27,1,48,17,'发起委托','接单前，代取人看不到码','PENDING_ACCEPT',c=BLUE)
    block(84,1,48,17,'受托人接单','接单后才可查看取件码','ACCEPTED')
    block(141,1,48,17,'柜台核销','验证身份、取件码和费用','PICKED')
    across(51,60,9.5);across(108,117,9.5)
    for x in (27,84,141):down(x,18,25)
    # Either active state permits the recipient to cancel or the delegate to decline.
    arr((27,21.5),(84,21.5),tip=False)
    dot(27,21.5);dot(84,21.5)
    block(27,25,48,17,'受托人退回','解除活动委托并换码','DECLINED',c=RED)
    block(84,25,48,17,'收件人撤回','撤回或改派后旧码失效','CANCELLED',c=RED)
    block(141,25,48,17,'出库后交接','保留实际取件人','生成四位交接码',c=BLUE)
    arr((141,42),(141,48),(27,48),(27,54))
    down(84,48,54);dot(84,48)
    down(141,48,54);dot(141,48)
    block(27,54,48,17,'签收前申诉','收件人说明交接异常','DISPUTED',c=RED)
    block(84,54,48,17,'提交送达凭证','放置须拍照，当面可留言','DELIVERED',c=BLUE)
    block(141,54,48,17,'当面核对','代取人输入交接码','核对成功后直接签收')
    across(60,51,62.5)
    # The owner can confirm already at PICKED. Keep the bypass clear of both cards.
    arr((112.5,48),(112.5,76.5),(84,76.5),tip=False)
    dot(112.5,48);dot(84,76.5)
    for x in (27,84,141):down(x,71,82)
    block(27,82,48,20,'管理员裁决','记录仲裁结论','RESOLVED',c=ORANGE)
    block(84,82,48,20,'收件人确认','取件后可直接确认收货','CONFIRMED',c=ORANGE)
    block(141,82,48,20,'当面签收','保存交接结果','CONFIRMED',c=ORANGE)
    return finish('delegation',{BLUE:'角色操作',GREEN:'业务处理',ORANGE:'交接记录',RED:'中止或争议'})
def storage():
    start(111,src('StationService','Bootstrap','Models','Db'))
    block(84,1,162,15,'Bootstrap.initialize  版本检查','读取 station_lock 中 id = 1 的 revision。当前版本为 10，旧版按顺序迁移。',icon='db',c=ORANGE)
    fork(84,16,[28,84,140],19.2,23)
    block(28,23,50,22,'基础资料  /  3 表','users','kinds','slots',c=BLUE)
    block(84,23,50,22,'包裹流转  /  3 表','parcels','parcel_cases','parcel_case_photos',c=GREEN)
    block(140,23,50,22,'寄件收款  /  4 表','outbound_orders   ·   wallet_ledger','payment_orders','station_qr_assets',c=ORANGE)
    txt(84,48.45,'按业务职责分组，组间不表示外键依赖',size=8.0)
    block(28,52,50,22,'通知审计  /  4 表','notices   ·   events','email_reminders','sms_logs',c=BLUE)
    block(84,52,50,22,'代取信用  /  4 表','delegations   ·   delegation_photos','delegation_pool','credit_ledger',c=GREEN)
    block(140,52,50,22,'协调控制  /  1 表','station_lock','写事务取得单行排他锁','版本行同时记录表结构版本',c=RED)
    block(84,81,162,20,'独立的唯一性约束','在库时占用 live_slot 和 live_code，出库后清空这两个字段','个人码订单以 live_payable_key 保证同渠道待付金额唯一，结算或取消后释放',icon='lock',c=ORANGE)
    return finish('storage',{BLUE:'基础台账',GREEN:'履约记录',ORANGE:'存储约束',RED:'协调锁表'})
if __name__=='__main__':
    success=[]
    for create in [architecture,reminders,recharge,clients,delegation,storage]:
        if not opts.only or create.__name__ in opts.only:success.append(create())
    if not success or not all(success):sys.exit(1)
