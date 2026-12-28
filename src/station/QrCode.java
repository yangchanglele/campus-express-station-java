package station;

import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 纯 JDK 17 实现的 ISO/IEC 18004 标准 QR Code 编码器（Byte 模式、纠错等级 M、Version 1–6，零外部依赖）。
 * 同时支持桌面端 Swing 直接按模块矩阵绘制与 Web 端零外链输出矢量 SVG，以及扫码枪/摄像头取件负载解析。
 */
public final class QrCode {
    private QrCode() {}

    /** 校园驿站电子取件二维码标准协议前缀。 */
    public static final String PAYLOAD_PREFIX = "ZZUEXP|V1|";

    /** 解析扫码枪/二维码识别文本后的结构化结果。 */
    public record ParsedScan(String kind, String tracking, String code, String raw) {
        public boolean isQrVoucher() { return "QR_VOUCHER".equals(kind); }
    }

    // Version 1..6（纠错等级 M）数据容量（字节）、总码字数、每块纠错码字数、块数、对齐图形中心坐标
    private static final int[] DATA_CAP = {0, 14, 26, 42, 62, 84, 106};
    private static final int[] TOTAL_CW = {0, 26, 44, 70, 100, 134, 172};
    private static final int[] EC_PER_BLK = {0, 10, 16, 26, 18, 24, 16};
    private static final int[] NUM_BLKS = {0, 1, 1, 1, 2, 2, 4};
    private static final int[][] ALIGN_POS = {
            {}, {}, {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34}
    };
    // ECC Level M（格式位 00），8 种掩模对应的预计算 15 位 BCH 格式信息（已与 101010000010010 异或）
    private static final int[] FORMAT_BITS_M = {
            0x5412, 0x5125, 0x5E7C, 0x5B4B, 0x45F9, 0x40CE, 0x4F97, 0x4AA0
    };

    private static final int[] GF_EXP = new int[512];
    private static final int[] GF_LOG = new int[256];
    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            GF_EXP[i] = x;
            GF_LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) x ^= 0x11D;
        }
        for (int i = 255; i < 512; i++) GF_EXP[i] = GF_EXP[i - 255];
    }

    /** 构造标准电子取件二维码负载：ZZUEXP|V1|<tracking>|<code>。 */
    public static String voucherPayload(String tracking, String code) {
        String t = tracking == null ? "" : tracking.trim().toUpperCase(Locale.ROOT);
        String c = code == null ? "" : code.trim();
        if (t.isEmpty() || c.isEmpty()) throw new IllegalArgumentException("运单号与取件码不能为空");
        return PAYLOAD_PREFIX + t + "|" + c;
    }

    /** 解析扫码枪或摄像头读取的二维码负载，兼容标准协议串与普通运单号/取件码/学号输入。 */
    public static ParsedScan parseScan(String rawInput) {
        String raw = rawInput == null ? "" : rawInput.trim();
        if (raw.isEmpty()) throw new IllegalArgumentException("请扫描二维码或输入取件码、运单号、学号");
        if (raw.toUpperCase(Locale.ROOT).startsWith(PAYLOAD_PREFIX)) {
            String[] parts = raw.split("\\|");
            if (parts.length == 4 && !parts[2].isBlank() && parts[3].trim().matches("[0-9]{6}")) {
                return new ParsedScan("QR_VOUCHER",
                        parts[2].trim().toUpperCase(Locale.ROOT), parts[3].trim(), raw);
            }
            throw new IllegalArgumentException("电子取件二维码格式受损，请刷新凭证后重扫");
        }
        return new ParsedScan("PLAIN", "", "", raw);
    }

    /** 将文本编码为标准 QR Code 布尔矩阵（true 表示深色模块，false 表示浅色背景）。 */
    public static boolean[][] encode(String text) {
        if (text == null || text.isEmpty()) throw new IllegalArgumentException("二维码内容不能为空");
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int ver = 0;
        for (int v = 1; v <= 6; v++) {
            if (data.length <= DATA_CAP[v]) { ver = v; break; }
        }
        if (ver == 0) throw new IllegalArgumentException("二维码内容超过单码承载上限（106 字节）");

        byte[] codewords = buildCodewords(data, ver);
        int size = 17 + 4 * ver;
        boolean[][] modules = new boolean[size][size];
        boolean[][] func = new boolean[size][size];

        drawFunctionPatterns(modules, func, ver);
        placeDataBits(modules, func, codewords);

        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        boolean[][] bestGrid = null;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] cand = applyMask(modules, func, mask);
            drawFormatBits(cand, mask);
            int p = penalty(cand);
            if (p < bestPenalty) {
                bestPenalty = p;
                bestMask = mask;
                bestGrid = cand;
            }
        }
        if (bestGrid == null) throw new IllegalStateException("二维码掩模生成失败");
        drawFormatBits(bestGrid, bestMask);
        return bestGrid;
    }

    /** 输出纯黑纯白无外链的标准矢量 SVG（可直接嵌入 Web 电子凭证卡与离线打印）。 */
    public static String toSvg(String text, int modulePx, int quietZone) {
        boolean[][] m = encode(text);
        int n = m.length;
        int q = Math.max(2, quietZone);
        int px = Math.max(2, modulePx);
        int dim = (n + 2 * q) * px;
        StringBuilder sb = new StringBuilder(n * n * 16);
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ")
          .append(dim).append(' ').append(dim)
          .append("\" width=\"").append(dim).append("\" height=\"").append(dim)
          .append("\" shape-rendering=\"crispEdges\" role=\"img\" aria-label=\"电子取件二维码\">")
          .append("<rect width=\"100%\" height=\"100%\" fill=\"#FFFFFF\"/>")
          .append("<path fill=\"#000000\" d=\"");
        for (int r = 0; r < n; r++) {
            int y = (r + q) * px;
            int c = 0;
            while (c < n) {
                if (!m[r][c]) { c++; continue; }
                int start = c;
                while (c < n && m[r][c]) c++;
                int x = (start + q) * px;
                int w = (c - start) * px;
                sb.append('M').append(x).append(' ').append(y)
                  .append('h').append(w).append('v').append(px).append('h').append(-w).append('z');
            }
        }
        sb.append("\"/></svg>");
        return sb.toString();
    }

    private static byte[] buildCodewords(byte[] data, int ver) {
        int ecLen = EC_PER_BLK[ver];
        int blocks = NUM_BLKS[ver];
        int totalDataCw = TOTAL_CW[ver] - ecLen * blocks;

        // 构造位流：Byte 模式指示符 0100（4 bit）+ 长度（8 bit）+ 数据字节 + 终止符 + 字节对齐 + 交替填充 0xEC/0x11
        byte[] dataCw = new byte[totalDataCw];
        int bitPos = 0;
        bitPos = appendBits(dataCw, bitPos, 0b0100, 4);
        bitPos = appendBits(dataCw, bitPos, data.length, 8);
        for (byte b : data) bitPos = appendBits(dataCw, bitPos, b & 0xFF, 8);
        int remBits = totalDataCw * 8 - bitPos;
        bitPos = appendBits(dataCw, bitPos, 0, Math.min(4, remBits));
        if ((bitPos & 7) != 0) bitPos += 8 - (bitPos & 7);
        int byteIdx = bitPos / 8;
        int padToggle = 0;
        while (byteIdx < totalDataCw) {
            dataCw[byteIdx++] = (byte) ((padToggle++ & 1) == 0 ? 0xEC : 0x11);
        }

        // 分块计算 Reed-Solomon 纠错码字并交织输出
        int shortBlkLen = totalDataCw / blocks;
        int numLongBlks = totalDataCw % blocks;
        int numShortBlks = blocks - numLongBlks;
        byte[][] dataBlks = new byte[blocks][];
        byte[][] ecBlks = new byte[blocks][];
        byte[] gen = rsGenerator(ecLen);
        int offset = 0;
        for (int i = 0; i < blocks; i++) {
            int len = shortBlkLen + (i >= numShortBlks ? 1 : 0);
            dataBlks[i] = new byte[len];
            System.arraycopy(dataCw, offset, dataBlks[i], 0, len);
            offset += len;
            ecBlks[i] = rsRemainder(dataBlks[i], gen);
        }

        byte[] result = new byte[TOTAL_CW[ver]];
        int k = 0;
        int maxDataLen = shortBlkLen + (numLongBlks > 0 ? 1 : 0);
        for (int i = 0; i < maxDataLen; i++) {
            for (int b = 0; b < blocks; b++) {
                if (i < dataBlks[b].length) result[k++] = dataBlks[b][i];
            }
        }
        for (int i = 0; i < ecLen; i++) {
            for (int b = 0; b < blocks; b++) result[k++] = ecBlks[b][i];
        }
        return result;
    }

    private static int appendBits(byte[] buf, int bitPos, int val, int len) {
        for (int i = len - 1; i >= 0; i--) {
            if (((val >>> i) & 1) != 0) {
                buf[bitPos >>> 3] |= (byte) (1 << (7 - (bitPos & 7)));
            }
            bitPos++;
        }
        return bitPos;
    }

    private static int gfMul(int a, int b) {
        if (a == 0 || b == 0) return 0;
        return GF_EXP[GF_LOG[a] + GF_LOG[b]];
    }

    private static byte[] rsGenerator(int degree) {
        byte[] res = new byte[degree];
        res[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                res[j] = (byte) gfMul(res[j] & 0xFF, root);
                if (j + 1 < degree) res[j] ^= res[j + 1];
            }
            root = gfMul(root, 0x02);
        }
        return res;
    }

    private static byte[] rsRemainder(byte[] data, byte[] gen) {
        int ecLen = gen.length;
        byte[] rem = new byte[ecLen];
        for (byte b : data) {
            int factor = (b ^ rem[0]) & 0xFF;
            System.arraycopy(rem, 1, rem, 0, ecLen - 1);
            rem[ecLen - 1] = 0;
            for (int j = 0; j < ecLen; j++) {
                rem[j] ^= (byte) gfMul(gen[j] & 0xFF, factor);
            }
        }
        return rem;
    }

    private static void drawFunctionPatterns(boolean[][] m, boolean[][] f, int ver) {
        int n = m.length;
        // 定位时序图形
        for (int i = 0; i < n; i++) {
            setFunc(m, f, 6, i, (i & 1) == 0);
            setFunc(m, f, i, 6, (i & 1) == 0);
        }
        // 三角位置探测图形（7x7 + 1 模块白分隔框）
        drawFinder(m, f, 3, 3);
        drawFinder(m, f, n - 4, 3);
        drawFinder(m, f, 3, n - 4);
        // 对齐图形（Version >= 2）
        int[] ap = ALIGN_POS[ver];
        for (int r : ap) {
            for (int c : ap) {
                if ((r == 6 && c == 6) || (r == 6 && c == n - 7) || (r == n - 7 && c == 6)) continue;
                drawAlignment(m, f, r, c);
            }
        }
        // 预留格式信息区域与固定暗模块
        for (int i = 0; i <= 8; i++) {
            if (i != 6) {
                setFunc(m, f, 8, i, false);
                setFunc(m, f, i, 8, false);
            }
        }
        for (int i = n - 8; i < n; i++) {
            setFunc(m, f, 8, i, false);
            setFunc(m, f, i, 8, false);
        }
        setFunc(m, f, n - 8, 8, true);
    }

    private static void drawFinder(boolean[][] m, boolean[][] f, int cr, int cc) {
        int n = m.length;
        for (int dr = -4; dr <= 4; dr++) {
            for (int dc = -4; dc <= 4; dc++) {
                int r = cr + dr, c = cc + dc;
                if (r < 0 || r >= n || c < 0 || c >= n) continue;
                int dist = Math.max(Math.abs(dr), Math.abs(dc));
                setFunc(m, f, r, c, dist != 2 && dist != 4);
            }
        }
    }

    private static void drawAlignment(boolean[][] m, boolean[][] f, int cr, int cc) {
        for (int dr = -2; dr <= 2; dr++) {
            for (int dc = -2; dc <= 2; dc++) {
                int dist = Math.max(Math.abs(dr), Math.abs(dc));
                setFunc(m, f, cr + dr, cc + dc, dist != 1);
            }
        }
    }

    private static void setFunc(boolean[][] m, boolean[][] f, int r, int c, boolean dark) {
        m[r][c] = dark;
        f[r][c] = true;
    }

    private static void placeDataBits(boolean[][] m, boolean[][] f, byte[] cw) {
        int n = m.length;
        int bitIdx = 0;
        int totalBits = cw.length * 8;
        boolean upward = true;
        for (int right = n - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int step = 0; step < n; step++) {
                int r = upward ? (n - 1 - step) : step;
                for (int dx = 0; dx < 2; dx++) {
                    int c = right - dx;
                    if (!f[r][c]) {
                        boolean dark = false;
                        if (bitIdx < totalBits) {
                            dark = ((cw[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1) != 0;
                            bitIdx++;
                        }
                        m[r][c] = dark;
                    }
                }
            }
            upward = !upward;
        }
    }

    private static boolean[][] applyMask(boolean[][] src, boolean[][] f, int mask) {
        int n = src.length;
        boolean[][] out = new boolean[n][n];
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) {
                boolean inv = !f[r][c] && switch (mask) {
                    case 0 -> ((r + c) & 1) == 0;
                    case 1 -> (r & 1) == 0;
                    case 2 -> (c % 3) == 0;
                    case 3 -> ((r + c) % 3) == 0;
                    case 4 -> (((r / 2) + (c / 3)) & 1) == 0;
                    case 5 -> ((r * c) % 2 + (r * c) % 3) == 0;
                    case 6 -> ((((r * c) % 2) + ((r * c) % 3)) & 1) == 0;
                    case 7 -> ((((r + c) % 2) + ((r * c) % 3)) & 1) == 0;
                    default -> false;
                };
                out[r][c] = src[r][c] ^ inv;
            }
        }
        return out;
    }

    private static void drawFormatBits(boolean[][] m, int mask) {
        int n = m.length;
        int bits = FORMAT_BITS_M[mask];
        for (int i = 0; i <= 5; i++) m[8][i] = ((bits >>> (14 - i)) & 1) != 0;
        m[8][7] = ((bits >>> 8) & 1) != 0;
        m[8][8] = ((bits >>> 7) & 1) != 0;
        m[7][8] = ((bits >>> 6) & 1) != 0;
        for (int i = 9; i < 15; i++) m[14 - i][8] = ((bits >>> (14 - i)) & 1) != 0;

        for (int i = 0; i < 8; i++) m[8][n - 1 - i] = ((bits >>> i) & 1) != 0;
        for (int i = 8; i < 15; i++) m[n - 15 + i][8] = ((bits >>> i) & 1) != 0;
        m[n - 8][8] = true;
    }

    private static int penalty(boolean[][] m) {
        int n = m.length, score = 0, darkCount = 0;
        // 规则 1：同行/同列连续 5 个及以上同色模块
        for (int r = 0; r < n; r++) {
            int runR = 1, runC = 1;
            for (int c = 0; c < n; c++) {
                if (m[r][c]) darkCount++;
                if (c > 0) {
                    if (m[r][c] == m[r][c - 1]) runR++;
                    else { if (runR >= 5) score += 3 + (runR - 5); runR = 1; }
                    if (m[c][r] == m[c - 1][r]) runC++;
                    else { if (runC >= 5) score += 3 + (runC - 5); runC = 1; }
                }
            }
            if (runR >= 5) score += 3 + (runR - 5);
            if (runC >= 5) score += 3 + (runC - 5);
        }
        // 规则 2：2x2 同色块
        for (int r = 0; r < n - 1; r++) {
            for (int c = 0; c < n - 1; c++) {
                boolean v = m[r][c];
                if (v == m[r][c + 1] && v == m[r + 1][c] && v == m[r + 1][c + 1]) score += 3;
            }
        }
        // 规则 3：1:1:3:1:1 伪定位模式
        for (int r = 0; r < n; r++) {
            for (int c = 0; c <= n - 11; c++) {
                if (matchFinderLike(m, r, c, true)) score += 40;
                if (matchFinderLike(m, c, r, false)) score += 40;
            }
        }
        // 规则 4：深色模块比例偏离 50%
        int pct = darkCount * 100 / (n * n);
        int k = Math.abs(pct - 50) / 5;
        score += k * 10;
        return score;
    }

    private static boolean matchFinderLike(boolean[][] m, int r, int c, boolean horiz) {
        boolean[] p1 = {true, false, true, true, true, false, true, false, false, false, false};
        boolean[] p2 = {false, false, false, false, true, false, true, true, true, false, true};
        boolean ok1 = true, ok2 = true;
        for (int i = 0; i < 11; i++) {
            boolean v = horiz ? m[r][c + i] : m[r + i][c];
            if (v != p1[i]) ok1 = false;
            if (v != p2[i]) ok2 = false;
        }
        return ok1 || ok2;
    }

    /**
     * 生成 100% 离线可打印的纯黑白 A4/热敏货架二维码贴纸页 HTML（无外链、含 @media print 精确分格）。
     * 供 Web 工作台与 Swing 桌面端共用，入库批量上架或勾选在库件后一键打印贴纸。
     */
    public static String buildShelfLabelSheetHtml(List<Models.Parcel> parcels,
                                                  Map<String, String> studentNames,
                                                  Map<String, String> kindNames,
                                                  String batchTitle) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MM-dd HH:mm");
        String title = (batchTitle == null || batchTitle.isBlank()) ? "校园快递驿站 · 离线货架二维码贴纸" : batchTitle.trim();
        StringBuilder sb = new StringBuilder(Math.max(4096, (parcels == null ? 1 : parcels.size()) * 1800));
        sb.append("<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\">")
          .append("<title>").append(escHtml(title)).append("</title>")
          .append("<style>")
          .append("*{box-sizing:border-box}body{margin:0;padding:14px;background:#f4f5f7;color:#000;font-family:'PingFang SC','Microsoft YaHei',sans-serif}")
          .append(".bar{display:flex;justify-content:space-between;align-items:center;max-width:960px;margin:0 auto 12px;padding:10px 14px;background:#fff;border:1px solid #000}")
          .append(".bar h1{margin:0;font-size:15px}.bar button{padding:6px 14px;border:1px solid #000;background:#000;color:#fff;font-size:13px;cursor:pointer;margin-left:8px}")
          .append(".bar button.ghost{background:#fff;color:#000}")
          .append(".grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px;max-width:960px;margin:0 auto}")
          .append(".lbl{background:#fff;border:1.5px solid #000;padding:10px 12px;display:grid;grid-template-columns:1fr 112px;gap:10px;align-items:center;page-break-inside:avoid;break-inside:avoid}")
          .append(".slot{font-size:26px;font-weight:800;letter-spacing:1px;line-height:1.05;border-bottom:1.5px solid #000;padding-bottom:4px;margin-bottom:6px;display:flex;justify-content:space-between;align-items:baseline}")
          .append(".code{font-family:Consolas,monospace;font-size:21px;font-weight:800;letter-spacing:2px}")
          .append(".meta{font-size:12px;line-height:1.55}.meta b{font-family:Consolas,monospace}")
          .append(".qr{text-align:center}.qr svg{width:108px;height:108px;display:block;margin:0 auto;border:1px solid #000}")
          .append(".qr span{display:block;margin-top:3px;font-size:10px;font-family:Consolas,monospace}")
          .append("@media print{body{background:#fff;padding:0}.bar{display:none!important}.grid{max-width:none;gap:6mm}@page{size:A4 portrait;margin:8mm}}")
          .append("</style></head><body>")
          .append("<div class=\"bar\"><h1>").append(escHtml(title)).append("（共 ")
          .append(parcels == null ? 0 : parcels.size()).append(" 张）</h1><div>")
          .append("<button onclick=\"window.print()\">立即打印 / 另存 PDF</button>")
          .append("<button class=\"ghost\" onclick=\"window.close()\">关闭</button></div></div>")
          .append("<div class=\"grid\">");
        if (parcels != null) {
            for (Models.Parcel p : parcels) {
                String stuName = studentNames == null ? "" : studentNames.getOrDefault(p.studentId(), "");
                String kindName = kindNames == null ? p.kindId() : kindNames.getOrDefault(p.kindId(), p.kindId());
                String payload = voucherPayload(p.tracking(), p.code());
                String svg = toSvg(payload, 3, 2);
                sb.append("<section class=\"lbl\"><div>")
                  .append("<div class=\"slot\"><span>").append(escHtml(p.slotId())).append("</span>")
                  .append("<span class=\"code\">").append(escHtml(p.code())).append("</span></div>")
                  .append("<div class=\"meta\">运单：<b>").append(escHtml(p.tracking())).append("</b><br>")
                  .append("收件：").append(escHtml(stuName.isEmpty() ? p.studentId() : (stuName + "（" + p.studentId() + "）"))).append("<br>")
                  .append("类型：").append(escHtml(kindName)).append(" · 截止 ").append(escHtml(fmt.format(p.deadline())))
                  .append("</div></div>")
                  .append("<div class=\"qr\">").append(svg).append("<span>ZZUEXP · V1</span></div>")
                  .append("</section>");
            }
        }
        sb.append("</div></body></html>");
        return sb.toString();
    }

    /** 生成标准出站电子面单二维码负载字符串（ZZUOUT|V1|<tracking>|<orderNo>）。 */
    static String outboundWaybillPayload(String trackingNo, String orderNo) {
        String code = (trackingNo == null || trackingNo.isBlank()) ? orderNo : trackingNo;
        return "ZZUOUT|V1|" + code + "|" + orderNo;
    }

    /** 为已支付出站寄件单生成 100% 离线可打印纯黑白热敏寄件面单（含标准 ISO/IEC 18004 二维码与验视章）。 */
    public static String buildOutboundWaybillHtml(Models.OutboundOrder o, String senderName) {
        String code = o.trackingNo().isEmpty() ? o.orderNo() : o.trackingNo();
        String payload = outboundWaybillPayload(code, o.orderNo());
        String svg = toSvg(payload, 4, 2);
        String yuan = java.math.BigDecimal.valueOf(o.feeCents(), 2).toPlainString();
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\">")
          .append("<title>出站寄件面单 · ").append(escHtml(code)).append("</title>")
          .append("<style>")
          .append("*{box-sizing:border-box}body{margin:0;padding:14px;background:#fff;color:#000;font-family:'PingFang SC','Microsoft YaHei',sans-serif}")
          .append(".wb{max-width:460px;margin:0 auto;border:2px solid #000;padding:12px 14px}")
          .append(".hd{display:flex;justify-content:space-between;align-items:baseline;border-bottom:2px solid #000;padding-bottom:6px;margin-bottom:8px}")
          .append(".hd b{font-size:20px}.hd span{font-family:Consolas,monospace;font-size:13px;font-weight:700}")
          .append(".trk{font-family:Consolas,monospace;font-size:22px;font-weight:800;letter-spacing:1.5px;padding:6px 8px;border:1.5px solid #000;background:#fff3a1;margin-bottom:8px;text-align:center}")
          .append(".mid{display:grid;grid-template-columns:1fr 124px;gap:10px;align-items:center;border-bottom:1.5px solid #000;padding-bottom:8px;margin-bottom:8px}")
          .append(".meta{font-size:13px;line-height:1.6}.qr{text-align:center}.qr svg{width:118px;height:118px;border:1px solid #000;display:block;margin:0 auto}")
          .append(".stamp{display:inline-block;border:1.5px solid #000;padding:2px 8px;font-weight:800;font-size:12px;margin-top:4px}")
          .append(".ft{font-size:12px;display:flex;justify-content:space-between;line-height:1.5}")
          .append("@media print{body{padding:0}@page{size:100mm 150mm;margin:4mm}}")
          .append("</style></head><body><section class=\"wb\">")
          .append("<div class=\"hd\"><b>").append(escHtml(o.carrier())).append(" · 校园驿站寄件面单</b>")
          .append("<span>").append(escHtml(o.orderNo())).append("</span></div>")
          .append("<div class=\"trk\">").append(escHtml(code)).append("</div>")
          .append("<div class=\"mid\"><div class=\"meta\">")
          .append("<b>收件人：</b>").append(escHtml(o.recipientName())).append("（").append(escHtml(o.recipientPhone())).append("）<br>")
          .append("<b>目的地：</b>").append(escHtml(o.destProvince())).append(" ").append(escHtml(o.destAddress())).append("<br>")
          .append("<b>寄件人：</b>").append(escHtml(senderName == null || senderName.isEmpty() ? o.studentId() : senderName + "（" + o.studentId() + "）")).append("<br>")
          .append("<b>物品 / 实重：</b>").append(escHtml(o.itemCategory())).append(" · ")
          .append(o.actualWeightGrams() > 0 ? o.actualWeightGrams() : o.estWeightGrams()).append("g")
          .append(o.insured() ? " · 保价" : "").append("<br>")
          .append("<span class=\"stamp\">").append(o.inspected() ? "✓ 已开箱验视 · 准予寄递" : "待验视").append("</span>")
          .append("</div><div class=\"qr\">").append(svg).append("<div style=\"font-size:10px;font-family:Consolas,monospace;margin-top:3px\">ZZUOUT · V1</div></div></div>")
          .append("<div class=\"ft\"><span>实付运费：<b>¥").append(yuan).append("</b>（").append(escHtml(o.payChannelLabel())).append("）</span>")
          .append("<span>郑州大学校园快递驿站</span></div>")
          .append("</section></body></html>");
        return sb.toString();
    }

    private static String escHtml(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
