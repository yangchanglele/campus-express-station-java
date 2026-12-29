"""Build a portable Windows x64 release from a clean JDK 17 compilation.

Uses Python 3.10+ standard library only. Local databases, user homes, gateways and
previous build directories are outside the input list. Nothing is installed.
"""
import argparse
import hashlib
import html
import json
import os
import posixpath
import re
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path, PurePosixPath

ROOT = Path(__file__).resolve().parents[1]
MODULES = (
    "java.desktop,java.instrument,java.management,java.naming,java.net.http,"
    "java.security.jgss,java.sql,java.scripting,java.compiler,jdk.charsets,"
    "jdk.crypto.ec,jdk.localedata,jdk.unsupported,jdk.zipfs,jdk.httpserver,"
    "jdk.naming.dns,jdk.net"
)
FIGURES = {
    "architecture": "整体架构与数据流",
    "reminders": "邮件与短信提醒",
    "recharge": "个人收款码自动充值",
    "clients": "Swing 与 Web 界面实现",
    "delegation": "代取与交接",
    "storage": "数据表与写入约束",
}
ROOT_FILES = (
    "Build.cmd", "Run.cmd", "RunWeb.cmd", "Cloud.cmd", "Test.cmd", "Check.cmd",
    "README.md", "LICENSE", "web-workbench/RunWeb.cmd", ".github/workflows/ci.yml",
    ".gitattributes", ".gitignore", "bench_data/manifest_sha256.json",
    "bench_data/README.md", "docs/flows/audit.json", "docs/feature-map.pdf", "docs/feature-map.audit.json",
)
FILE_GROUPS = (
    "src/station/*.java", "src/station/assets/*.png", "src/station/assets/*.ttf",
    "test/station/*.java", "web-workbench/src/station/*.java",
    "web-workbench/test/station/*.java", "web-workbench/web/*.html",
    "web-workbench/web/*.js", "web-workbench/web/*.css", "web-workbench/web/*.svg",
    "web-workbench/web/feature-map.pdf", "web-workbench/web/fonts/*.woff",
    "web-workbench/web/assets/*.svg", "web-workbench/web/assets/*.png",
    "web-workbench/web/js/*.js", "scripts/*.py", "scripts/*.sh",
    "scripts/java-env.cmd", "scripts/guide.html", "lib/README.md",
    "lib/*LICENSE.txt", "lib/LXGWWenKai-OFL.txt", "docs/*.md", "docs/flows/README.md",
)
LIBS = ("h2-2.3.232.jar", "mysql-connector-j-8.4.0.jar", "flatlaf-3.5.4.jar")
REPORT = "docs/system-design-report.pdf"
ASSIGNMENT = "期末考试系统设计总结文档.pdf"
GITHUB = "https://github.com/yangchanglele/campus-express-station-java"
INTRO = """校园快递驿站包裹管理与代取系统
Windows x64 离线交付包

请先完整解压到可写文件夹。双击“打开导览.html”可离线查看报告、功能图和六幅链路图。

一、桌面版
1. 双击 Check.cmd，首次启动自动创建 H2 教学库。新库应显示 OK  H2  196 parcels。
2. 自检窗口提示成功后，双击 Run.cmd。请保留启动窗口，关闭主窗体可退出程序。
3. 登录页可填入管理员、站员和两名学生的演示账号。

二、浏览器版
双击 RunWeb.cmd，出现 started 提示后打开 http://127.0.0.1:18960/ 。
在命令窗口按 Ctrl+C 停止。Web 和 Swing 各用一份本地库，请在同一端走完整个流程。

三、账号与操作
管理员 admin / Admin123      站员 staff / Staff123
收件人 20250001 / Student123     受托人 20250002 / Student123
先给 20250001 入库普通件。发起当面交接委托，20250002 接单后显示六位取件码。
站员核销后使用收件人提供的四位交接码完成签收。

四、测试和配置
双击 Test.cmd 执行业务、HTTP 与窗口测试。自动操作窗口时请稍候。
Test.cmd --headless 跳过图形桌面。内置 Java 17 可运行和测试，重新编译请安装 JDK 17 并运行 Build.cmd。
默认使用本地库，不必填写云数据库、邮件、短信和收款资料。Cloud.cmd 仅供另行配置 MySQL 时使用。
真实邮件、短信、收款通知依赖自己的配置。请勿向演示联系人发消息或使用真实资金。
首次运行后产生的 data 与 web-workbench/data 是私有资料，不要随程序转发。

五、文件
报告位于 __REPORT__，六幅可编辑图位于 docs/flows，六组实验数据位于 bench_data。
运行说明见 docs/operations.md。重新打包前请从干净的 Git 仓库开始，运行 python scripts/verify_docs.py。
SHA256SUMS.txt 保存除清单自身外全部文件的 SHA-256。
"""


def run(args, cwd=ROOT):
    env = {k: v for k, v in os.environ.items()
           if not k.upper().startswith("STATION_") and k.upper() not in
           {"JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "JDK_JAVAC_OPTIONS"}}
    subprocess.run([str(x) for x in args], cwd=cwd, env=env, check=True)


def compile_java(jdk, tmp):
    tools = jdk / "bin"
    paths = ("src/station", "web-workbench/src/station",
             "test/station", "web-workbench/test/station")
    paths = [sorted(ROOT.glob(directory + "/*.java")) for directory in paths]
    if not all(paths):
        raise RuntimeError("Incomplete checkout: missing source files")
    common = [tools / "javac.exe", "--release", "17", "-encoding", "UTF-8"]
    run([*common, "-cp", "lib/*", "-d", tmp / "classes", *paths[0], *paths[1]])
    run([*common, "-cp", str(tmp / "classes") + ";lib/*",
         "-d", tmp / "test-classes", *paths[2], *paths[3]])


def new_runtime(jdk, tmp):
    target = tmp / "runtime"
    run([jdk / "bin/jlink.exe", "--module-path", jdk / "jmods",
         "--add-modules", MODULES, "--include-locales=en,zh,zh-CN,zh-TW",
         "--compress=2", "--no-header-files", "--no-man-pages", "--strip-debug",
         "--output", target])
    for name in ("LICENSE", "ASSEMBLY_EXCEPTION", "ADDITIONAL_LICENSE_INFO",
                 "README.md", "version.txt", "NOTICE", "NOTICE.txt"):
        if (jdk / name).is_file():
            shutil.copyfile(jdk / name, target / name)
    return target


def render_guide(report):
    cards = []
    for key, label in FIGURES.items():
        base = "docs/flows/" + key
        cards.append(f'<figure><a href="{base}.pdf"><img src="{base}.png" alt="{label}"></a>'
                     f'<figcaption><strong>{label}</strong><a href="{base}.pdf">PDF</a>'
                     f'<a href="{base}.svg">SVG</a></figcaption></figure>')
    tpl = (ROOT / "scripts/guide.html").read_text(encoding="utf-8")
    return tpl.replace("__REPORT__", html.escape(report)).replace("__FIGURES__", "\n".join(cards))


def local_markdown(content, filename, report, compact):
    parent = posixpath.dirname(filename) or "."

    def link(m):
        href = m[1]
        if "://" in href or href.startswith("#"):
            return m[0]
        original = posixpath.normpath(posixpath.join(parent, href))
        if original == REPORT:
            return "](" + posixpath.relpath(report, parent) + ")"
        if compact and original.startswith("screenshots/"):
            return "](https://raw.githubusercontent.com/yangchanglele/" \
                   "campus-express-station-java/main/" + original + ")"
        return m[0]

    return re.sub(r"\]\(([^)]+)\)", link, content)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--out", type=Path, default=ROOT / "dist/campus-express-windows-x64.zip")
    ap.add_argument("--folder", default="campus-express-windows-x64")
    ap.add_argument("--jdk", type=Path, default=os.environ.get("JAVA_HOME") or None)
    ap.add_argument("--runtime", type=Path, help="Existing clean Windows x64 jlink image to reuse")
    ap.add_argument("--report", type=Path, help="Private hand-in only. Place this PDF in the ZIP root")
    ap.add_argument("--compact", action="store_true", help="Link screenshot gallery online")
    ap.add_argument("--previews", type=Path, help="Optional lighter PNG exports of the same 15 figures")
    args = ap.parse_args()
    if not args.jdk or not (args.jdk / "bin/javac.exe").is_file():
        ap.error("Set JAVA_HOME or pass --jdk pointing to a Windows x64 JDK 17")
    if not re.fullmatch(r"[\w .-]+", args.folder) or args.folder.strip(" .") != args.folder:
        ap.error("Use a single plain folder name")
    if args.out.suffix.lower() != ".zip":
        ap.error("--out must end in .zip")
    if args.out.exists():
        ap.error(f"Output already exists. Choose a new --out path: {args.out}")
    if args.report and not args.report.is_file():
        ap.error("Report path does not exist")
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="station-win-") as temp:
        tmp = Path(temp)
        jdk = args.jdk.resolve()
        compile_java(jdk, tmp)
        runtime = args.runtime.resolve() if args.runtime else new_runtime(jdk, tmp)
        if not (runtime / "bin/java.exe").is_file() or not (runtime / "legal/java.base").is_dir():
            raise RuntimeError("Missing Windows Java runtime or legal notices")
        if 'JAVA_VERSION="17.' not in (runtime / "release").read_text(encoding="utf-8"):
            raise RuntimeError("Use Java 17 to build the bundled runtime")

        manifest = json.loads((ROOT / "bench_data/manifest_sha256.json").read_text(encoding="utf-8"))
        files = {name: ROOT / name for name in ROOT_FILES}
        for pattern in FILE_GROUPS:
            for path in ROOT.glob(pattern):
                files[path.relative_to(ROOT).as_posix()] = path
        for name in LIBS:
            files["lib/" + name] = ROOT / "lib" / name
        for name, record in manifest.items():
            src = ROOT / "bench_data" / name
            if not re.fullmatch(r"exp[1-6]_[a-z0-9_]+\.(csv|json|txt)", name):
                raise ValueError("Unexpected experiment filename")
            if hashlib.sha256(src.read_bytes()).hexdigest() != record["sha256"]:
                raise ValueError("Checksum mismatch: " + name)
            files["bench_data/" + name] = src
        for name in FIGURES:
            for ext in ("png", "pdf", "svg"):
                src = "docs/flows/" + name + "." + ext
                files[src] = ROOT / src
        for src in (ROOT / "docs/images").glob("*.png"):
            files["docs/images/" + src.name] = (args.previews / src.name if args.previews else src)
        if not args.compact:
            for path in (ROOT / "screenshots").rglob("*.png"):
                files[path.relative_to(ROOT).as_posix()] = path
        report = ASSIGNMENT if args.report else REPORT
        files[report] = args.report or ROOT / REPORT
        for directory in ("classes", "test-classes"):
            for path in (tmp / directory).rglob("*.class"):
                files[path.relative_to(tmp).as_posix()] = path
        for path in runtime.rglob("*"):
            if path.is_file():
                files["runtime/" + path.relative_to(runtime).as_posix()] = path

        bundled = {}
        for rel, src in files.items():
            if (not src.is_file() or src.is_symlink() or ".." in PurePosixPath(rel).parts or
                    rel.lower().endswith((".key", ".p12", ".db", ".env", ".pem")) or
                    ".campus-express-" in rel or "data" in PurePosixPath(rel).parts):
                raise ValueError("Missing or disallowed file: " + rel)
            data = src.read_bytes()
            if rel.endswith(".md") and not rel.startswith("runtime/"):
                data = local_markdown(data.decode("utf-8"), rel, report, args.compact).encode("utf-8")
            elif rel.endswith(".cmd"):
                data = data.replace(b"\r\n", b"\n").replace(b"\n", b"\r\n")
            bundled[rel] = data
        bundled["打开导览.html"] = render_guide(report).encode("utf-8")
        notes = INTRO.replace("__REPORT__", report).replace("\n", "\r\n")
        bundled["先读我.txt"] = notes.encode("utf-8-sig")
        sums = "".join(f"{hashlib.sha256(data).hexdigest()}  {key}\n"
                       for key, data in sorted(bundled.items()))
        bundled["SHA256SUMS.txt"] = sums.encode("utf-8")
        with zipfile.ZipFile(tmp / "release.zip", "x", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
            for rel, data in sorted(bundled.items()):
                z.writestr(args.folder + "/" + rel, data)
        with zipfile.ZipFile(tmp / "release.zip") as z:
            if z.testzip() is not None or len(z.infolist()) != len(bundled):
                raise RuntimeError("Archive integrity check failed")
        with (tmp / "release.zip").open("rb") as inp, args.out.open("xb") as out:
            shutil.copyfileobj(inp, out)
    print(f"{len(bundled)} files, {args.out.stat().st_size:,} bytes, {args.out}")
    print("SHA-256", hashlib.sha256(args.out.read_bytes()).hexdigest())


if __name__ == "__main__":
    main()
