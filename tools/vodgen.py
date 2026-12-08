#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
vodgen.py —— 视频站 → 插件 zip（MVP：browserPlay 兜底型）

用法:
    python3 tools/vodgen.py <站点URL> [--name 插件名] [--jar plugin/spider-final.jar] [--kw 测试关键词]

做三件事:
  1. 探测站点类型（优先识别苹果CMS / MacCMS V10）
  2. 用真实关键词跑一次"搜索"，确认列表规则能出数据
  3. 生成 api.json（tag=browserPlay：只给列表，点条目用 App 内置浏览器打开详情页）
     打包成 <插件名>-<短hash>.zip（目录名=插件名，UTF-8 + 0x800 标志位）

为什么 MVP 先用 browserPlay：
  视频站的播放地址通常要从"播放页"再解析（player_aaaa / m3u8），一步生成容易翻车；
  而 browserPlay 只要有列表就能用：App 打开详情页后自己捕获视频，成功率 100%。
  后续可以在此基础上升级成原生播放（解析 m3u8 → vod_play_url）。
"""
import argparse
import hashlib
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request
import zipfile

UA = ("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/120.0 Safari/537.36")


def fetch(url, timeout=20):
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Referer": url})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read().decode("utf-8", "replace"), r.geturl(), int(r.status)


def safe_name(s):
    s = re.sub(r'[\\/:*?"<>|]', "", s or "").strip()
    return s[:24] or "视频站"


# 已知站点的"指纹 → 规则模板"（命中就不靠猜，直接套）
PROFILES = {
    # 西瓜卡通（AMP/Nuxt，搜索 /search?q=，列表 div.topic-list-box）
    "xgcartoon": dict(
        search="/search?q={{key}}",
        list="class.topic-list-box",
        name="class.h3@text",
        href="a@href",
        cover="amp-img@src",
        remark="class.topic-list-item--author@text",
        explore=[
            ("全部", "/classify?type=%2a&region=%2a&state=%2a&filter=%2a"),
            ("国漫", "/classify?type=%2a&region=cn&state=%2a&filter=%2a"),
            ("日本", "/classify?type=%2a&region=jp&state=%2a&filter=%2a"),
            ("韩国", "/classify?type=%2a&region=kr&state=%2a&filter=%2a"),
            ("欧美", "/classify?type=%2a&region=en&state=%2a&filter=%2a"),
            ("连载中", "/classify?type=%2a&region=%2a&state=serial&filter=%2a"),
            ("已完结", "/classify?type=%2a&region=%2a&state=published&filter=%2a"),
        ],
    ),
}


def detect(html, base):
    """返回 (kind, info)。kind: maccms_v10 / unknown"""
    info = {}
    if "topic-list-box" in html:
        info["profile"] = "xgcartoon"
        info.update(PROFILES["xgcartoon"])
        return "profile:xgcartoon", info
    if re.search(r"/index\.php/(vod|ajax|user)/", html) or "maccms" in html.lower() or "vod_play_url" in html:
        info["search_ajax"] = "/index.php/ajax/data?mid=1&tid=&page=1&limit=20&wd={kw}"
        info["detail"] = "/index.php/vod/detail/id/{id}.html"
        info["type_page"] = "/index.php/vod/type/id/{tid}.html"
        return "maccms_v10", info
    return "unknown", info


def try_maccms_search(base, info, kw):
    url = base.rstrip("/") + info["search_ajax"].format(kw=urllib.parse.quote(kw))
    try:
        body, final, status = fetch(url)
    except Exception as e:
        return None, f"搜索接口请求失败: {e}"
    try:
        data = json.loads(body)
    except Exception:
        return None, "搜索接口不是 JSON（可能不是苹果CMS或需要登录）"
    items = data.get("list") or []
    if not items:
        return None, "搜索接口返回 0 条（换一个关键词再试，或站点关闭了 ajax）"
    return {"url": url, "count": len(items), "sample": items[0]}, None


def build_explore(html, base, info):
    """从首页导航里找分类链接，生成 explore 列表"""
    out, seen = [], set()
    for m in re.finditer(r'<a[^>]+href="([^"]*(?:vod|type|show)[^"]*)"[^>]*>(.*?)</a>', html, re.S | re.I):
        href, text = m.group(1), re.sub(r"<[^>]+>", "", m.group(2)).strip()
        if not text or len(text) > 12:
            continue
        if href.startswith("//"):
            href = "https:" + href
        u = urllib.parse.urljoin(base, href)
        if not u.startswith(base):
            continue
        # 只收分类页
        if not re.search(r"/(type|show|list)/", u):
            continue
        key = (text, u)
        if key in seen:
            continue
        seen.add(key)
        out.append({"title": text, "url": u})
        if len(out) >= 12:
            break
    # 给分类页补 {{page}} 模板（苹果CMS：/index.php/vod/type/id/1/page/2.html）
    for e in out:
        m = re.match(r"^(.*/index\.php/vod/type/id/\d+)\.html$", e["url"])
        if m:
            cand = m.group(1) + "/page/{{page}}.html"
            try:
                fetch(cand.replace("{{page}}", "2"), timeout=8)
                e["url"] = cand
            except Exception:
                pass
    return out


def build_plugin(base, name, info, explore, key_suffix):
    key = "vl_" + key_suffix
    if info.get("profile"):
        p = info
        site = {
            "key": key, "name": name, "type": 3,
            "api": "csp_JsonRuleSpider",
            "searchable": 1, "quickSearch": 1, "filterable": 1,
            "ext": {
                "url": base,
                "tag": "browserPlay",
                "search": p["search"],
                "ruleSearch": {
                    "list": p["list"], "name": p["name"],
                    "href": p["href"], "cover": p["cover"], "remark": p["remark"],
                },
                "explore": explore,
            },
        }
        return {"sites": [site], "parses": [], "lives": [], "flags": [],
                "wallpaper": "", "spider": "./spider-final.jar"}
    site = {
        "key": key,
        "name": name,
        "type": 3,
        "api": "csp_JsonRuleSpider",
        "searchable": 1,
        "quickSearch": 1,
        "filterable": 1,
        "ext": {
            "url": base,
            "tag": "browserPlay",
            "search": info["search_ajax"].replace("page=1", "page={{page}}").replace("{kw}", "{{key}}"),
            "ruleSearch": {
                "list": "$.list",
                "name": "vod_name",
                "href": "$.vod_id@js:'" + info["detail"] + "'.replace('{id}', result)",
                "cover": "vod_pic",
                "remark": "vod_remarks",
            },
            "explore": explore,
        },
    }
    return {"sites": [site], "parses": [], "lives": [], "flags": [], "wallpaper": "", "spider": "./spider-final.jar"}


def write_zip(out_dir, plugin_name, api, jar_path):
    d = os.path.join(out_dir, plugin_name)
    os.makedirs(d, exist_ok=True)
    with open(os.path.join(d, "api.json"), "w", encoding="utf-8") as f:
        json.dump(api, f, ensure_ascii=False, indent=2)
    if jar_path and os.path.exists(jar_path):
        import shutil
        shutil.copy2(jar_path, os.path.join(d, "spider-final.jar"))
    zp = os.path.join(out_dir, plugin_name + ".zip")
    if os.path.exists(zp):
        os.remove(zp)
    with zipfile.ZipFile(zp, "w", zipfile.ZIP_DEFLATED) as z:
        z.write(d, plugin_name + "/")
        z.write(os.path.join(d, "api.json"), plugin_name + "/api.json")
        if os.path.exists(os.path.join(d, "spider-final.jar")):
            z.write(os.path.join(d, "spider-final.jar"), plugin_name + "/spider-final.jar")
    return d, zp


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("url")
    ap.add_argument("--name", default=None)
    ap.add_argument("--jar", default=os.path.join(os.path.dirname(__file__), "..", "plugin", "spider-final.jar"))
    ap.add_argument("--kw", default="电影")
    ap.add_argument("--out", default=os.path.join(os.path.dirname(__file__), "..", "plugin"))
    args = ap.parse_args()

    base = args.url if args.url.startswith("http") else "https://" + args.url
    base = base.rstrip("/")
    print(f"[1/4] 打开站点 {base}")
    try:
        html, final, status = fetch(base)
    except Exception as e:
        print(f"❌ 打不开: {e}")
        sys.exit(1)
    base = re.match(r"(https?://[^/]+)", final or base).group(1)
    print(f"    HTTP {status}，最终地址 {base}")

    print("[2/4] 识别站点类型")
    kind, info = detect(html, base)
    print(f"    类型: {kind}")

    if kind.startswith("profile:"):
        prof = PROFILES[kind.split(":", 1)[1]]
        url = base + prof["search"].replace("{{key}}", urllib.parse.quote(args.kw))
        print(f"[3/4] 用关键词「{args.kw}」验证搜索页")
        try:
            body, _, _ = fetch(url)
            n = body.count("topic-list-box")
            print(f"    {'✅' if n else '⚠️'} 搜索页命中 {n} 个列表项")
        except Exception as e:
            print(f"    ⚠️  搜索页请求失败: {e}")

    if kind == "maccms_v10":
        print(f"[3/4] 用关键词「{args.kw}」验证搜索接口")
        res, err = try_maccms_search(base, info, args.kw)
        if res:
            print(f"    ✅ 搜索可用：{res['count']} 条，样例：{res['sample'].get('vod_name')}")
        else:
            print(f"    ⚠️  {err}")
            print("    → 仍可生成 browserPlay 插件，但搜索可能为空；建议换关键词或改用分类入口")
    elif kind == "unknown":
        print("    ⚠️  未识别出已知站点类型；将生成空搜索的 browserPlay 插件（建议加 profile）")

    explore = build_explore(html, base, info)
    if kind.startswith("profile:"):
        prof = PROFILES[kind.split(":", 1)[1]]
        explore = [{"title": t, "url": base + u} for t, u in prof.get("explore", [])]
        kept = []
        for e in explore:
            try:
                body, _, _ = fetch(e["url"], timeout=12)
                if body.count("topic-list-box") > 0:
                    kept.append(e)
            except Exception:
                pass
        explore = kept
    if kind.startswith("profile:"):
        for e in explore:
            sep = "&" if "?" in e["url"] else "?"
            try:
                body, _, _ = fetch(e["url"] + sep + "page=2", timeout=10)
                if body and len(body) > 5000:
                    e["url"] = e["url"] + sep + "page={{page}}"
            except Exception:
                pass
    if kind.startswith("profile:") and not explore:
        for t, path in (("每日更新", "/today"), ("国产更新表", "/update-calendar?region=CN"), ("日本更新表", "/update-calendar?region=JP")):
            explore.append({"title": t, "url": base + path})
    print(f"    分类入口: {len(explore)} 个" + (f"，如 {explore[0]['title']}" if explore else ""))

    suffix = hashlib.md5((base + time.strftime("%Y%m%d")).encode()).hexdigest()[:6]
    if args.name:
        name = safe_name(args.name)
    else:
        host = re.sub(r"^https?://(www\.)?", "", base).split("/")[0]
        # IP / 端口这类没意义的名字，退回 <title> 或"视频站"
        if re.match(r"^[\d.:]+$", host):
            t = re.search(r"<title[^>]*>(.*?)</title>", html, re.S | re.I)
            name = safe_name(re.sub(r"[-_|].*$", "", (t.group(1).strip() if t else "")).strip()) if t else "视频站"
        else:
            t = re.search(r"<title[^>]*>(.*?)</title>", html, re.S | re.I)
            title = re.split(r"[-_|]", t.group(1).strip())[0].strip() if t else ""
            name = safe_name(title or host.split(".")[0])
    plugin_name = f"{name}-{suffix}"
    api = build_plugin(base, args.name or name, info, explore, suffix)

    out_dir = os.path.normpath(args.out)
    d, zp = write_zip(out_dir, plugin_name, api, args.jar)
    print(f"[4/4] 已生成：{d}")
    print(f"       zip：{zp}  ({os.path.getsize(zp)//1024} KB)")
    print("\n安装后行为：搜索/分类出列表 → 点条目 → App 内置浏览器打开详情页 → 捕获播放")


if __name__ == "__main__":
    main()
