#!/usr/bin/env python3
"""Point nav-defaults.json at the bundled palette sprite emblems.

Each default link and search engine gets its own coloured emblem symbol from
palette-icons.js (categories keep their pn-cat-* logos, quick links keep pn-code).
The script is idempotent; re-running it writes the same icon ids.

Run from the repository root:

    python tools/replace-default-icons.py
"""

from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULTS = ROOT / "src" / "main" / "resources" / "data" / "nav-defaults.json"

CATEGORY_LOGOS = {
    "cat-common": "pn-cat-common",
    "cat-design": "pn-cat-design",
    "cat-social-storage": "pn-cat-cloud",
    "cat-tools": "pn-cat-tools",
    "cat-dev": "pn-cat-dev",
    "cat-games": "pn-cat-games",
}

# Fallback for links that are not part of the bundled defaults.
CATEGORY_LINK_ICONS = {
    "cat-common": "pn-common",
    "cat-design": "pn-design",
    "cat-social-storage": "pn-cloud",
    "cat-tools": "pn-tools",
    "cat-dev": "pn-dev",
    "cat-games": "pn-game",
}

# One dedicated emblem per default site (QQ邮箱 appears in two categories and
# intentionally shares pn-qqmail).
LINK_ICONS = {
    "link-c1-02": "pn-tencent-video", "link-c1-04": "pn-wechat-file", "link-c1-05": "pn-egame",
    "link-c1-06": "pn-douyu", "link-c1-07": "pn-huya", "link-c1-08": "pn-kugou",
    "link-c1-09": "pn-qqmusic", "link-c1-10": "pn-wangyi-music", "link-c1-11": "pn-kuaishou",
    "link-c1-12": "pn-douyin", "link-c1-13": "pn-cctv", "link-c1-14": "pn-tieba",
    "link-c1-15": "pn-qqmail", "link-c1-16": "pn-weibo", "link-c1-17": "pn-bilibili",
    "link-c1-18": "pn-taobao", "link-c1-19": "pn-iqiyi", "link-c1-20": "pn-youku",
    "link-c1-21": "pn-baidu",
    "link-c2-01": "pn-officeplus", "link-c2-02": "pn-gaoding", "link-c2-03": "pn-sucai",
    "link-c2-04": "pn-qianku", "link-c2-05": "pn-tuguaishou", "link-c2-06": "pn-zcool",
    "link-c2-07": "pn-iconfont", "link-c2-08": "pn-iconfinder", "link-c2-09": "pn-uiii",
    "link-c3-01": "pn-zhihu", "link-c3-02": "pn-douban", "link-c3-03": "pn-jianshu",
    "link-c3-04": "pn-aliyunpan", "link-c3-05": "pn-baidupan", "link-c3-06": "pn-lanzou",
    "link-c3-07": "pn-xunleipan", "link-c3-08": "pn-onedrive", "link-c3-09": "pn-tianyipan",
    "link-c3-10": "pn-ucpan", "link-c3-11": "pn-qqmail", "link-c3-12": "pn-gmail",
    "link-c3-13": "pn-hotmail", "link-c3-14": "pn-netease-mail", "link-c3-15": "pn-sina-mail",
    "link-c3-16": "pn-aliyun-mail",
    "link-c4-01": "pn-onlinetools", "link-c4-02": "pn-ip-query", "link-c4-03": "pn-doc-convert",
    "link-c4-04": "pn-google-translate", "link-c4-05": "pn-youdao", "link-c4-06": "pn-html-run",
    "link-c4-08": "pn-wepe", "link-c4-09": "pn-code-format", "link-c4-10": "pn-js-obfuscate",
    "link-c4-13": "pn-icp",
    "link-c4-14": "pn-photopea",
    "link-c5-01": "pn-w3school", "link-c5-02": "pn-github", "link-c5-03": "pn-gitee",
    "link-c5-05": "pn-csdn", "link-c5-06": "pn-cdnjs", "link-c5-07": "pn-bytedance-cdn",
    "link-c5-08": "pn-fontawesome", "link-c5-09": "pn-msdn", "link-c5-10": "pn-tencent-cloud",
    "link-c5-11": "pn-aliyun",
    "link-c6-01": "pn-4399", "link-c6-02": "pn-7k7k", "link-c6-03": "pn-lol",
    "link-c6-04": "pn-yjwj", "link-c6-05": "pn-steam", "link-c6-06": "pn-honor",
    "link-c6-07": "pn-3dm",
}

# Engines that mirror a default site reuse its emblem.
ENGINE_ICONS = {
    "engine-baidu": "pn-baidu", "engine-bing": "pn-bing", "engine-sogou": "pn-sogou",
    "engine-zhihu": "pn-zhihu", "engine-bilibili": "pn-bilibili", "engine-weibo": "pn-weibo",
    "engine-google": "pn-google", "engine-fanyi": "pn-fanyi",
}


def sprite(icon_id: str) -> str:
    return (
        f'<svg class="icon" aria-hidden="true">'
        f'<use xlink:href="#{icon_id}"></use></svg>'
    )


def main() -> None:
    data = json.loads(DEFAULTS.read_text(encoding="utf-8"))
    replaced = 0

    for category in data.get("categories", []):
        category["icon"] = sprite(CATEGORY_LOGOS.get(category["name"], "pn-cat-common"))
        replaced += 1
        fallback = CATEGORY_LINK_ICONS.get(category["name"], "pn-link")
        for link in category.get("links", []):
            link["icon"] = sprite(LINK_ICONS.get(link["name"], fallback))
            replaced += 1

    for engine in data.get("searchEngines", []):
        engine["icon"] = sprite(ENGINE_ICONS.get(engine["name"], "pn-search"))
        replaced += 1

    for quick_link in data.get("quickLinks", []):
        quick_link["icon"] = sprite("pn-code")
        replaced += 1

    DEFAULTS.write_text(
        json.dumps(data, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(f"updated {replaced} icon fields in {DEFAULTS.relative_to(ROOT)}")


if __name__ == "__main__":
    main()