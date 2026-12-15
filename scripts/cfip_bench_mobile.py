#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""手机端 001 优选 IP 测速（单文件 / 纯 Python 标准库 / 无需 WorkBuddy）。

一条命令完成：读链接清单 -> 抓订阅页 -> 提取 ip:端口 -> v2rayN 式 TCPing
-> 删掉 -1 与 >100ms -> 国家编码解析 -> 按国家分组、组内延迟升序
-> 结果直接提交到 GitHub TsYILL/TsYJD 的 001 文件。

设计约束：
  * 不依赖电脑、不依赖腾讯文档连接器、不依赖 DPAPI（那是 Windows 专属）。
  * 不写任何结果文件到本地；结果唯一落点是 GitHub 001。
  * 测速从「运行本脚本的设备」的网络发出，即手机网络视角才是真实口径。
  * 001 表格链接数量不固定：清单以 GitHub 仓库 001_urls.txt 为准，自适应增减。

Termux 首次部署：
  pkg install python
  python cfip_bench_mobile.py          # 首次会提示输入 PAT 并保存到 ~/.cfip/token
  python cfip_bench_mobile.py --dry-run --print   # 只测算不提交

令牌来源（按优先级）：
  1. 环境变量 GITHUB_PAT_001
  2. ~/.cfip/token（首次交互输入后自动保存，权限 600）
fine-grained PAT 只需 Repository permissions -> Contents = Read and write。
"""
import argparse
import base64
import getpass
import json
import os
import re
import socket
import ssl
import sys
import threading
import time
import urllib.error
import urllib.request
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor

OWNER, REPO = "TsYILL", "TsYJD"
RESULT_PATH, URLS_PATH, BRANCH = "001", "001_urls.txt", "main"
TOKEN_FILE = os.path.join(os.path.expanduser("~"), ".cfip", "token")

# 仓库清单不可用时的兜底清单（仅保底，正常流程以 001_urls.txt 为准）
FALLBACK_URLS = """https://bestcf.pages.dev/domain/all.txt
https://bestcf.pages.dev/vps789/top100.txt
https://bestcf.pages.dev/domain/ygkkk/all.txt
https://bestcf.pages.dev/domain/qms/all.txt
https://bestcf.pages.dev/wetest/ipv4.txt
https://bestcf.pages.dev/uouin/all.txt
https://bestcf.pages.dev/xinyitang3/ipv4.txt
https://bestcf.pages.dev/lzj/all.txt
https://bestcf.pages.dev/cfyes/ipv4.txt
https://api.soso.sryze.cc/AutoSubFBot.txt
https://bestcf.pages.dev/tiancheng/all.txt
https://bestcf.pages.dev/tiancheng2/all.txt
https://bestcf.pages.dev/gslege/Cfxyz.txt
https://bestcf.pages.dev/gslege/SG.txt
https://bestcf.pages.dev/gslege/DE.txt
https://bestcf.pages.dev/gslege/US.txt
https://cf.junzhen.qzz.io/best_ips.txt
https://cf.junzhen.qzz.io/best_ips_bj.txt
https://raw.githubusercontent.com/svip-s/cloudflare_ip/refs/heads/main/best_ips.txt
https://raw.githubusercontent.com/love-ztm/cfip/refs/heads/main/best_ips.txt
https://raw.githubusercontent.com/love-ztm/cfip/refs/heads/main/ubest_ips.txt
https://bestcf.pages.dev/zhixuanwang/ipv4-onlyip.txt
https://bestcf.pages.dev/vvhan/ipv4.txt
https://raw.githubusercontent.com/ymyuuu/IPDB/refs/heads/main/BestCF/bestcfv4.txt
https://raw.githubusercontent.com/yuanxiawan/cfipv4db/refs/heads/main/cfip.txt
https://raw.githubusercontent.com/yuanxiawan/ipscan-pages/refs/heads/main/output/ips.txt
https://bestcf.pages.dev/cmliu/all.txt
https://raw.githubusercontent.com/cmliu/WorkerVless2sub/refs/heads/main/addressesapi.txt
https://raw.githubusercontent.com/LancelotRar/best-cf-ips/refs/heads/main/best-cf-ip-scanned-top400.txt
https://raw.githubusercontent.com/joname1/BestCFip/refs/heads/main/ipv4.txt
https://raw.githubusercontent.com/ahang39/router/refs/heads/main/all.txt
https://raw.githubusercontent.com/einsitang/my-fast-cf-ip/refs/heads/master/fastips.txt
https://raw.githubusercontent.com/hubbylei/bestcf/refs/heads/main/bestcf.txt
https://raw.githubusercontent.com/gshtwy/CF-DNS-Clone/refs/heads/main/wetest-cloudflare-v4.txt
https://raw.githubusercontent.com/JieChaoCC/cf-ip-auto/refs/heads/main/data/ipapi.txt
https://bestcf.pages.dev/nirevil/ipv4.txt
https://raw.githubusercontent.com/200111226011qw-debug/cf-ip-screener/refs/heads/main/result/clean-ips.txt
https://raw.githubusercontent.com/meishero/cf-bestip/refs/heads/main/best_ip_dianxin.txt
https://raw.githubusercontent.com/meishero/cf-bestip/refs/heads/main/best_ip_yidong.txt
https://raw.githubusercontent.com/cdngogo/CFIP/refs/heads/main/best_ips.txt
https://raw.githubusercontent.com/burylove-baby/cf-ips/refs/heads/main/asia.txt
https://raw.githubusercontent.com/bigshark1024/cfip/refs/heads/main/best_ips.txt
https://raw.githubusercontent.com/Romaluo/cf-ip/refs/heads/main/IP.txt
https://raw.githubusercontent.com/xianyuyimu/cfip/refs/heads/main/results/ip.txt
https://raw.githubusercontent.com/PAzzxb/cf-residential-ips/refs/heads/main/%E5%AE%B6%E5%AE%BD%E5%85%A5%E5%8F%A3_%E5%B7%B2%E9%AA%8C%E8%AF%8121.txt
https://raw.githubusercontent.com/wshdliu/cf-us-residential-edgetunnel/refs/heads/main/output/add.txt
https://bestcf.pages.dev/random-region/US/all.txt
https://bestcf.pages.dev/random-region/DE/all.txt
https://bestcf.pages.dev/random-region/NL/all.txt
https://bestcf.pages.dev/random-region/JP/all.txt
https://bestcf.pages.dev/random-region/HK/all.txt
https://bestcf.pages.dev/random-region/SG/all.txt
https://bestcf.pages.dev/random-region/FI/all.txt
https://bestcf.pages.dev/random-region/FR/all.txt
https://bestcf.pages.dev/random-region/LV/all.txt
https://bestcf.pages.dev/random-region/PL/all.txt
https://bestcf.pages.dev/random-region/GB/all.txt
https://bestcf.pages.dev/random-region/EE/all.txt
https://bestcf.pages.dev/random-region/SE/all.txt
https://bestcf.pages.dev/random-region/CH/all.txt
https://bestcf.pages.dev/random-region/CA/all.txt
https://bestcf.pages.dev/random-region/KZ/all.txt
https://bestcf.pages.dev/random-region/CZ/all.txt
https://bestcf.pages.dev/random-region/AT/all.txt
https://bestcf.pages.dev/random-region/IN/all.txt
https://bestcf.pages.dev/random-region/BG/all.txt
https://bestcf.pages.dev/random-region/ES/all.txt
https://bestcf.pages.dev/random-region/RU/all.txt
https://bestcf.pages.dev/random-region/KR/all.txt
https://bestcf.pages.dev/random-region/DK/all.txt
https://bestcf.pages.dev/random-region/RO/all.txt
https://bestcf.pages.dev/random-region/TR/all.txt
https://bestcf.pages.dev/random-region/AU/all.txt
https://bestcf.pages.dev/random-region/LT/all.txt
https://bestcf.pages.dev/random-region/IT/all.txt
https://bestcf.pages.dev/random-region/AE/all.txt
https://bestcf.pages.dev/random-region/TW/all.txt
https://bestcf.pages.dev/random-region/MY/all.txt
https://bestcf.pages.dev/random-region/MD/all.txt
https://bestcf.pages.dev/random-region/RS/all.txt
https://bestcf.pages.dev/random-region/IL/all.txt
https://bestcf.pages.dev/random-region/GR/all.txt
https://bestcf.pages.dev/random-region/IE/all.txt
https://bestcf.pages.dev/random-region/BR/all.txt
https://bestcf.pages.dev/random-region/ID/all.txt
https://bestcf.pages.dev/random-region/MX/all.txt
https://bestcf.pages.dev/random-region/IS/all.txt
https://bestcf.pages.dev/random-region/UA/all.txt
https://bestcf.pages.dev/random-region/CY/all.txt
https://bestcf.pages.dev/random-region/TH/all.txt
https://bestcf.pages.dev/random-region/BE/all.txt
https://bestcf.pages.dev/random-region/HU/all.txt
https://bestcf.pages.dev/random-region/AM/all.txt
https://bestcf.pages.dev/random-region/VN/all.txt
https://bestcf.pages.dev/random-region/NO/all.txt
https://bestcf.pages.dev/random-region/SK/all.txt
https://bestcf.pages.dev/random-region/CL/all.txt
https://bestcf.pages.dev/random-region/BY/all.txt
https://bestcf.pages.dev/random-region/ZA/all.txt
https://bestcf.pages.dev/random-region/DO/all.txt"""

ISO2 = set("""AE AM AT AU BE BG BR BY CA CH CL CY CZ DE DK DO EE ES FI FR GB GR HK HU ID IE IL IN
IS IT JP KR KZ LT LV MD MX MY NL NO PL RO RS RU SE SG SK TH TR TW UA US VN ZA CN""".split())

IATA = {
    "LAX":"US","SJC":"US","SFO":"US","IAD":"US","EWR":"US","SEA":"US","SIN":"SG","HKG":"HK",
    "FRA":"DE","NRT":"JP","KIX":"JP","AMS":"NL","LHR":"GB","CDG":"FR","ARN":"SE","HEL":"FI",
    "ICN":"KR","TPE":"TW","SYD":"AU","YYZ":"CA","MXP":"IT","MAD":"ES","WAW":"PL","VIE":"AT",
    "ZRH":"CH","DXB":"AE","GRU":"BR","JNB":"ZA","BOM":"IN","KUL":"MY","BKK":"TH","IST":"TR",
    "TLV":"IL","DUB":"IE","CPH":"DK","OSL":"NO","RIX":"LV","VNO":"LT","TLL":"EE","OTP":"RO",
    "BUD":"HU","PRG":"CZ","ATH":"GR","BEG":"RS","SVO":"RU","ALA":"KZ","MSQ":"BY","SCL":"CL",
    "MEX":"MX","CGK":"ID","KEF":"IS","LCA":"CY","BRU":"BE","EVN":"AM","SGN":"VN","KBP":"UA",
    "MIA":"US","ORD":"US","DFW":"US","ATL":"US","BOS":"US","DEN":"US","PHX":"US","IAH":"US",
    "MCI":"US","STL":"US",
}
CN_NAME = {
    "美国":"US","新加坡":"SG","德国":"DE","日本":"JP","中国香港":"HK","香港":"HK",
    "中国台湾":"TW","台湾":"TW","荷兰":"NL","芬兰":"FI","法国":"FR","英国":"GB",
    "加拿大":"CA","韩国":"KR","澳大利亚":"AU","意大利":"IT","西班牙":"ES",
    "俄罗斯":"RU","印度":"IN","巴西":"BR","瑞士":"CH","瑞典":"SE","挪威":"NO",
    "波兰":"PL","土耳其":"TR","泰国":"TH","越南":"VN","马来西亚":"MY",
}

LINE_RE = re.compile(r"^\s*\[?(\d{1,3}(?:\.\d{1,3}){3})\]?:(\d{2,5})\s*(?:[#](.*))?\s*$")
EXPLICIT_RE = re.compile(r"(?:^|[\s|/#(（,，])([A-Z]{2})(?:$|[\s|/#)）,，])")
IATA_RE = re.compile(r"\b([A-Z]{3})\b")
REGION_RE = re.compile(r"random-region/([A-Z]{2})/")
FILE_RE = re.compile(r"/([A-Z]{2})\.txt")
RESULT_LINE = re.compile(r"^\d+\.\d+\.\d+\.\d+:\d+#[A-Z]{2}$")


def log(*a):
    print(*a, file=sys.stderr, flush=True)


# ---------- 凭据 ----------

def get_token():
    t = (os.environ.get("GITHUB_PAT_001") or "").strip()
    if t:
        log("[凭据] 环境变量 GITHUB_PAT_001")
        return t
    if os.path.exists(TOKEN_FILE):
        t = open(TOKEN_FILE, encoding="utf-8").read().strip()
        if t:
            log("[凭据] 本机", TOKEN_FILE)
            return t
    if not sys.stdin.isatty():
        raise SystemExit("未找到令牌：请设置 GITHUB_PAT_001，或交互式运行一次以保存到 ~/.cfip/token")
    t = getpass.getpass("GitHub PAT (Contents: Read and write): ").strip()
    if not t:
        raise SystemExit("令牌为空，已取消")
    os.makedirs(os.path.dirname(TOKEN_FILE), exist_ok=True)
    with open(TOKEN_FILE, "w", encoding="utf-8") as f:
        f.write(t)
    try:
        os.chmod(TOKEN_FILE, 0o600)
    except OSError:
        pass
    log("[凭据] 已保存到", TOKEN_FILE, "（权限 600，勿同步云盘/截图）")
    return t


def api(path):
    return "https://api.github.com/repos/{}/{}/contents/{}".format(OWNER, REPO, path)


def call(method, url, token, body=None):
    headers = {"Authorization": "Bearer " + token,
               "Accept": "application/vnd.github+json",
               "X-GitHub-Api-Version": "2022-11-28",
               "User-Agent": "cfip-bench-mobile"}
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers=headers)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=40) as f:
            raw = f.read()
            return f.status, (json.loads(raw) if raw else {}), dict(f.headers)
    except urllib.error.HTTPError as e:
        return e.code, {"error": e.read().decode("utf-8", "replace")[:400]}, dict(e.headers)


def read_remote(path, token):
    st, d, _ = call("GET", api(path) + "?ref=" + BRANCH, token)
    if st != 200:
        return None, None
    text = base64.b64decode(d.get("content", "")).decode("utf-8") if d.get("content") else ""
    return d.get("sha"), text


def write_remote(path, token, content, message):
    """返回 (状态, commit)；内容相同则跳过，不产生空提交。"""
    sha, remote = read_remote(path, token)
    if remote == content:
        return "unchanged", ""
    body = {"message": message, "content": base64.b64encode(content.encode("utf-8")).decode("ascii"),
            "branch": BRANCH}
    if sha:
        body["sha"] = sha
    st, out, hh = call("PUT", api(path), token, body)
    if st not in (200, 201):
        need = hh.get("X-Accepted-GitHub-Permissions") or hh.get("x-accepted-github-permissions")
        raise SystemExit("提交失败: {} {} | 所需权限: {}".format(st, out.get("error", ""), need))
    commit = out.get("commit", {}).get("sha", "?")
    _, back = read_remote(path, token)
    if back != content:
        raise SystemExit("提交后回读校验不一致，请手动检查远端文件")
    return "updated", commit


# ---------- 链接清单 ----------

def parse_urls_text(text):
    """从文本解析 001 表格的链接列表，数量不固定，去重保序。"""
    return list(dict.fromkeys(
        l.strip().strip("|").strip() for l in text.splitlines()
        if l.strip().startswith("http")
    ))


def load_urls(token, a):
    if a.sync_urls:
        urls = parse_urls_text(open(a.sync_urls, encoding="utf-8").read())
        if not urls:
            raise SystemExit("--sync-urls 文件里没有有效 http 链接")
        content = "\n".join(urls) + "\n"
        status, commit = write_remote(URLS_PATH, token, content,
                                      "Update 001_urls: sync subscription list ({} urls)".format(len(urls)))
        log("[清单] 已同步 {} 条链接到仓库 {} ({})".format(len(urls), URLS_PATH, status))
        return urls
    if a.urls_file:
        urls = parse_urls_text(open(a.urls_file, encoding="utf-8").read())
        log("[清单] 本地文件 {} 条链接".format(len(urls)))
        return urls
    _, text = read_remote(URLS_PATH, token)
    if text:
        urls = parse_urls_text(text)
        log("[清单] 仓库 {} 读取 {} 条链接（数量以实际为准）".format(URLS_PATH, len(urls)))
        return urls
    urls = parse_urls_text(FALLBACK_URLS)
    log("[清单] 仓库清单不可用，启用内置兜底 {} 条链接".format(len(urls)))
    return urls


def fetch(url):
    try:
        req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
        with urllib.request.urlopen(req, timeout=15, context=ssl.create_default_context()) as r:
            return url, r.read().decode("utf-8", "replace")
    except Exception:
        return url, ""


def parse_entries(pages):
    seen, out = set(), []
    for url, body in pages:
        for raw in body.splitlines():
            line = raw.strip()
            if not line or line.startswith("#") or line.startswith("@@@"):
                continue
            m = LINE_RE.match(line)
            if not m:
                continue
            ip, port = m.group(1), int(m.group(2))
            if any(int(x) > 255 for x in ip.split(".")) or not (1 <= port <= 65535):
                continue
            addr = "{}:{}".format(ip, port)
            if addr in seen:
                continue
            seen.add(addr)
            out.append({"ip": ip, "port": port, "addr": addr,
                        "remark": (m.group(3) or "").strip(), "url": url})
    return out


# ---------- 测速与国家编码（口径与桌面技能完全一致）----------

def tcping(e, timeout):
    t = time.perf_counter()
    try:
        with socket.create_connection((e["ip"], e["port"]), timeout=timeout):
            pass
        return int((time.perf_counter() - t) * 1000)
    except Exception:
        return -1


def from_url(url):
    m = REGION_RE.search(url)
    if m and m.group(1) in ISO2:
        return m.group(1)
    m = FILE_RE.search(url)
    if m and m.group(1) in ISO2:
        return m.group(1)
    return None


def from_remark(remark):
    if not remark:
        return None
    upper = remark.upper()
    for m in EXPLICIT_RE.finditer(upper):
        if m.group(1) in ISO2:
            return m.group(1)
    for name, code in CN_NAME.items():
        if name in remark:
            return code
    for m in IATA_RE.finditer(upper):
        if m.group(1) in IATA:
            return IATA[m.group(1)]
    cps = [ord(c) for c in remark]
    for i, a in enumerate(cps[:-1]):
        b = cps[i + 1]
        if 0x1F1E6 <= a <= 0x1F1FF and 0x1F1E6 <= b <= 0x1F1FF:
            code = chr(a - 0x1F1E6 + 65) + chr(b - 0x1F1E6 + 65)
            if code in ISO2:
                return code
    return None


_geo_cache = {}
_geo_lock = threading.Lock()


def geoip(ip):
    with _geo_lock:
        if ip in _geo_cache:
            return _geo_cache[ip]
    code = "ZZ"
    for url in ("http://ip-api.com/json/{}?fields=status,countryCode".format(ip),
                "https://ipwho.is/{}".format(ip)):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(req, timeout=5) as r:
                d = json.loads(r.read().decode("utf-8", "replace"))
            c = (d.get("countryCode") or d.get("country_code") or "").upper()
            if d.get("status", "success") == "success" and c in ISO2:
                code = c
                break
        except Exception:
            continue
    with _geo_lock:
        _geo_cache[ip] = code
    return code


# ---------- 主流程 ----------

def main():
    ap = argparse.ArgumentParser(description="手机端 001 优选 IP 测速并更新 GitHub 001")
    ap.add_argument("--max-delay", type=int, default=100, help="延迟上限 ms，默认 100")
    ap.add_argument("--timeout", type=float, default=2.0, help="单次 TCP 握手超时秒，默认 2.0")
    ap.add_argument("--concurrency", type=int, default=100, help="测速并发数，默认 100")
    ap.add_argument("--no-geoip", action="store_true", help="国家编码解析不出时记为 ZZ，不走在线 GeoIP")
    ap.add_argument("--sync-urls", metavar="FILE",
                     help="把本地链接清单同步到仓库 001_urls.txt 后继续跑批（用于 001 表格更新后）")
    ap.add_argument("--urls-file", metavar="FILE", help="临时用本地清单覆盖仓库清单（调试用）")
    ap.add_argument("--dry-run", action="store_true", help="只测算不提交，配合 --print 输出结果行")
    ap.add_argument("--print", dest="show", action="store_true", help="把结果行打印到 stdout")
    a = ap.parse_args()

    t0 = time.time()
    token = get_token()
    urls = load_urls(token, a)
    log("[1/6] 目标 {} 条链接，开始抓取订阅页…".format(len(urls)))
    with ThreadPoolExecutor(max_workers=20) as ex:
        pages = [(u, b) for u, b in ex.map(fetch, urls) if b.strip()]
    log("[2/6] 成功 {}/{} 个页面".format(len(pages), len(urls)))

    entries = parse_entries(pages)
    log("[3/6] 唯一 ip:端口 {} 个，TCPing 测速（并发 {}，超时 {}s，从本机网络发出）…".format(
        len(entries), a.concurrency, a.timeout))
    with ThreadPoolExecutor(max_workers=a.concurrency) as ex:
        delays = list(ex.map(lambda e: tcping(e, a.timeout), entries))
    reachable = sum(1 for d in delays if d >= 0)
    log("[4/6] 测速完成：可连通 {}，超时/不可达 {}".format(reachable, len(delays) - reachable))

    kept_idx = [i for i, d in enumerate(delays) if 0 <= d <= a.max_delay]
    kept = [entries[i] for i in kept_idx]
    log("[5/6] 删除 -1 与 >{}ms 后保留 {} 个，解析国家编码…".format(a.max_delay, len(kept)))
    with ThreadPoolExecutor(max_workers=8) as ex:
        codes = list(ex.map(
            lambda e: from_url(e["url"]) or from_remark(e["remark"])
            or ("ZZ" if a.no_geoip else geoip(e["ip"])), kept))

    groups = defaultdict(list)
    for i, e in enumerate(kept):
        groups[codes[i]].append({"addr": e["addr"], "delay": delays[kept_idx[i]],
                                 "cc": codes[i], "ip": e["ip"]})
    lines = [r["addr"] + "#" + cc
             for cc in sorted(groups) for r in sorted(groups[cc], key=lambda x: x["delay"])]
    bad = [l for l in lines if not RESULT_LINE.match(l)]
    if bad:
        raise SystemExit("结果行格式异常: {}".format(bad[:5]))
    log("[6/6] 完成：{} 条，{} 个国家/地区，耗时 {:.1f}s".format(
        len(lines), len(groups), time.time() - t0))
    log("分组：", {k: len(v) for k, v in sorted(groups.items())})

    if a.show:
        sys.stdout.write("\n".join(lines) + ("\n" if lines else ""))
    if a.dry_run:
        print("dry-run {} lines (not submitted)".format(len(lines)))
        return
    if not lines:
        raise SystemExit("结果为空，拒绝提交（避免误清空远端 001）")

    content = "\n".join(lines) + "\n"
    status, commit = write_remote(RESULT_PATH, token, content,
                                  "Update 001: refresh preferred IP benchmark results ({} nodes)".format(len(lines)))
    if status == "unchanged":
        log("[跳过] 远端 001 已是最新（{} 行）".format(len(lines)))
        print("unchanged")
    else:
        log("[完成] commit {} | {} 行，回读一致".format(commit, len(lines)))
        print("updated {}".format(commit))


if __name__ == "__main__":
    main()
