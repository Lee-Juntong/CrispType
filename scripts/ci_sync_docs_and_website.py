#!/usr/bin/env python3
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
"""
Deterministic Release Metadata Synchronizer for CrispType (轻言).

Runs automatically inside `.github/workflows/release-apk.yml` after every signed APK release
(and can also be invoked standalone locally) to keep:
  - `README.md` (Simplified Chinese & English sections)
  - `website/index.html` (JSON-LD, OpenGraph, Bento stats, Topbar/Hero/Install download links & SHA-256)
  - `website/app.js` (fallback release metadata & lexicon stats)
  - `website/llms.txt`
  - `website/llms-full.txt`
  - `website/sitemap.xml`
100% synchronized with the latest published GitHub Release.
"""

from __future__ import annotations

import datetime as dt
import hashlib
import os
import pathlib
import re
import struct
import sys


REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
REPO_SLUG = os.environ.get("GITHUB_REPOSITORY", "Lee-Juntong/CrispType")
DEFAULT_CERT_SHA256 = "a525587df0695f95172b5ada789d07c11f3a63f3f537b4478abf4df83b026cae"


def parse_gradle_version() -> tuple[str, str]:
    gradle_path = REPO_ROOT / "app/build.gradle.kts"
    if not gradle_path.exists():
        return "2.6.1", "261"
    txt = gradle_path.read_text(encoding="utf-8")
    m_name = re.search(r'versionName\s*=\s*"([^"]+)"', txt)
    m_code = re.search(r"versionCode\s*=\s*(\d+)", txt)
    return (
        m_name.group(1) if m_name else "2.6.1",
        m_code.group(1) if m_code else "261",
    )


def parse_lexicon_counts() -> tuple[int, int, int]:
    env_cn = os.environ.get("CN_ENTRY_COUNT")
    env_en = os.environ.get("EN_ENTRY_COUNT")
    env_bg = os.environ.get("BIGRAM_ENTRY_COUNT")
    if env_cn and env_en and env_bg:
        return int(env_cn), int(env_en), int(env_bg)

    mmap_path = REPO_ROOT / "app/src/main/assets/crisptype_mmap.bin"
    if mmap_path.exists() and mmap_path.stat().st_size >= 32:
        with mmap_path.open("rb") as f:
            magic, _ver, bg_cnt, _bg_off, cn_cnt, _cn_off, en_cnt, _en_off = struct.unpack(
                "<4sIIIIIII", f.read(32)
            )
        if magic == b"CTB2" and cn_cnt > 0 and en_cnt > 0:
            return int(cn_cnt), int(en_cnt), int(bg_cnt)

    assets = REPO_ROOT / "app/src/main/assets"
    cn_tsv = assets / "cn_lexicon.tsv"
    en_tsv = assets / "en_lexicon.tsv"
    bg_tsv = assets / "cn_bigrams.tsv"
    if cn_tsv.exists() and en_tsv.exists():
        cn_c = sum(1 for line in cn_tsv.open("r", encoding="utf-8") if "\t" in line)
        en_c = sum(1 for line in en_tsv.open("r", encoding="utf-8") if "\t" in line)
        bg_c = (
            sum(1 for line in bg_tsv.open("r", encoding="utf-8") if "\t" in line)
            if bg_tsv.exists()
            else 83743
        )
        return cn_c, en_c, bg_c

    return 1840046, 57382, 420000


def read_existing_index_release_meta() -> tuple[str | None, str | None, str | None]:
    index_path = REPO_ROOT / "website/index.html"
    if not index_path.exists():
        return None, None, None
    txt = index_path.read_text(encoding="utf-8")
    m_ver = re.search(r'"softwareVersion":\s*"([^"]+)"', txt)
    m_size = re.search(r'"fileSize":\s*"([^"]+)"', txt)
    m_date = re.search(r'"datePublished":\s*"([^"]+)"', txt)
    return (
        m_ver.group(1) if m_ver else None,
        m_size.group(1) if m_size else None,
        m_date.group(1) if m_date else None,
    )


def asset_version_token(rel_path: str, ver_code: str) -> str:
    asset_path = REPO_ROOT / rel_path
    if not asset_path.is_file():
        raise RuntimeError(f"[ci_sync_docs_and_website] Missing website asset for hashing: {rel_path}")
    sha256_8 = hashlib.sha256(asset_path.read_bytes()).hexdigest()[:8]
    return f"{ver_code}-{sha256_8}"


def validate_website_css_imports(ver_code: str) -> None:
    website_dir = REPO_ROOT / "website"
    if not website_dir.exists():
        return
    import_re = re.compile(
        r'@import\s+(?:url\(\s*([\'"]?)([^)\'"]+)\1\s*\)|([\'"])([^\'"]+)\3)',
        re.IGNORECASE,
    )
    versioned_local_re = re.compile(rf"\?v={re.escape(ver_code)}-[0-9a-f]{{8}}\b")
    for css_path in sorted(website_dir.glob("*.css")):
        raw = css_path.read_text(encoding="utf-8")
        stripped = re.sub(r"/\*[\s\S]*?\*/", "", raw)
        for match in import_re.finditer(stripped):
            target = (match.group(2) or match.group(4) or "").strip()
            if not target or target.startswith(("http://", "https://", "//")):
                continue
            if not versioned_local_re.search(target):
                raise RuntimeError(
                    f"[ci_sync_docs_and_website] Unversioned local @import in {css_path.name}: {target}"
                )


def resolve_release_context() -> dict[str, str]:
    g_ver, g_code = parse_gradle_version()
    ver = os.environ.get("VERSION_NAME", "").strip() or g_ver
    ver_code = os.environ.get("VERSION_CODE", "").strip() or g_code
    tag = os.environ.get("RELEASE_TAG", "").strip() or f"v{ver}"
    if not tag.startswith("v"):
        tag = f"v{tag}"

    apk_name = os.environ.get("FINAL_APK_BASENAME", "").strip() or f"CrispType-android-arm64-v{ver}.apk"
    apk_path_str = os.environ.get("FINAL_APK", "").strip()
    apk_path = pathlib.Path(apk_path_str) if apk_path_str else (REPO_ROOT / apk_name)

    existing_ver, existing_size, existing_date = read_existing_index_release_meta()
    same_existing_ver = existing_ver == ver

    apk_size_mb = os.environ.get("APK_SIZE_MB", "").strip()
    if not apk_size_mb:
        if apk_path.exists():
            apk_size_mb = f"{apk_path.stat().st_size / (1024 * 1024):.1f} MB"
        elif same_existing_ver and existing_size:
            apk_size_mb = existing_size
        else:
            apk_size_mb = "38.5 MB"

    apk_sha = os.environ.get("APK_SHA256", "").strip()
    if not apk_sha and apk_path.exists():
        apk_sha = hashlib.sha256(apk_path.read_bytes()).hexdigest()

    cert_sha = os.environ.get("CERT_SHA256", "").strip() or DEFAULT_CERT_SHA256
    rel_date = os.environ.get("RELEASE_DATE", "").strip()
    if not rel_date:
        if not apk_path.exists() and same_existing_ver and existing_date:
            rel_date = existing_date
        else:
            rel_date = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%d")

    cn_cnt, en_cnt, bg_cnt = parse_lexicon_counts()
    tot_cnt = cn_cnt + en_cnt

    parts = ver.split(".")
    major_minor = f"{parts[0]}.{parts[1]}" if len(parts) >= 2 else ver

    versioned_url = f"https://github.com/{REPO_SLUG}/releases/download/{tag}/{apk_name}"
    latest_alias_url = f"https://github.com/{REPO_SLUG}/releases/latest/download/CrispType-android-arm64-latest.apk"
    release_tag_url = f"https://github.com/{REPO_SLUG}/releases/tag/{tag}"

    return {
        "ver": ver,
        "major_minor": major_minor,
        "ver_code": ver_code,
        "tag": tag,
        "apk_name": apk_name,
        "apk_size_mb": apk_size_mb,
        "apk_sha": apk_sha,
        "cert_sha": cert_sha,
        "rel_date": rel_date,
        "cn_cnt": f"{cn_cnt:,}",
        "en_cnt": f"{en_cnt:,}",
        "bg_cnt": f"{bg_cnt:,}",
        "tot_cnt": f"{tot_cnt:,}",
        "cn_wan": f"{cn_cnt / 10000.0:.1f}",
        "en_wan": f"{en_cnt / 10000.0:.1f}",
        "tot_wan": f"{tot_cnt / 10000.0:.1f}",
        "bg_wan": f"{bg_cnt / 10000.0:.1f}" if bg_cnt >= 100000 else f"{bg_cnt / 10000.0:.2f}",
        "tot_short_en": f"{tot_cnt / 1000000.0:.2f}M" if tot_cnt >= 1000000 else f"{round(tot_cnt / 1000.0)}K",
        "bg_short_en": f"{bg_cnt / 1000000.0:.2f}M" if bg_cnt >= 1000000 else f"{round(bg_cnt / 1000.0)}K",
        "versioned_url": versioned_url,
        "latest_alias_url": latest_alias_url,
        "release_tag_url": release_tag_url,
    }


def must_sub(pattern: str, repl: str, text: str, label: str, flags: int = 0) -> str:
    new_text, count = re.subn(pattern, repl, text, flags=flags)
    if count == 0:
        raise RuntimeError(f"[ci_sync_docs_and_website] Pattern did not match in {label}: {pattern}")
    return new_text


def sync_readme(ctx: dict[str, str]) -> bool:
    p = REPO_ROOT / "README.md"
    if not p.exists():
        return False
    orig = p.read_text(encoding="utf-8")
    s = orig

    s = must_sub(
        r"\[v\d+\.\d+(?:\.\d+)? 核心特性\]\(#核心特性\)",
        f"[v{ctx['major_minor']} 核心特性](#核心特性)",
        s,
        "README nav zh",
    )
    s = must_sub(
        r"\[v\d+\.\d+(?:\.\d+)? Key Features\]\(#key-features\)",
        f"[v{ctx['major_minor']} Key Features](#key-features)",
        s,
        "README nav en",
    )
    s = must_sub(
        r"\| 核心维度 \| 轻言 CrispType `v[\d.]+` \|",
        f"| 核心维度 | 轻言 CrispType `v{ctx['ver']}` |",
        s,
        "README table zh",
    )
    s = must_sub(
        r"\| Dimension \| CrispType \(轻言\) `v[\d.]+` \|",
        f"| Dimension | CrispType (轻言) `v{ctx['ver']}` |",
        s,
        "README table en",
    )
    s = must_sub(
        r"releases/download/v[\d.]+/CrispType-android-arm64-v[\d.]+\.apk",
        f"releases/download/{ctx['tag']}/{ctx['apk_name']}",
        s,
        "README direct versioned download url",
    )
    s = must_sub(
        r"CrispType-android-arm64-v[\d.]+\.apk",
        ctx["apk_name"],
        s,
        "README apk filename",
    )
    s = must_sub(
        r"无缝升级至 `v[\d.]+`",
        f"无缝升级至 `v{ctx['ver']}`",
        s,
        "README seamless upgrade zh",
    )
    s = must_sub(
        r"Installing `v[\d.]+` updates in place",
        f"Installing `v{ctx['ver']}` updates in place",
        s,
        "README seamless upgrade en",
    )
    s = re.sub(
        r"\*\*[\d.]+ 万全(?:领域现代| A–Z )词条 \+ [\d.]+ 万对话二元语法\*\*",
        f"**{ctx['tot_wan']} 万全领域现代词条 + {ctx['bg_wan']} 万对话二元语法**",
        s,
    )
    s = re.sub(
        r"<br/>[\d.]+ 万 mmap 词库 & 端侧上下文语义消歧",
        f"<br/>{ctx['tot_wan']} 万 mmap 词库 & 端侧上下文语义消歧",
        s,
    )
    s = re.sub(
        r"\*\*(?:\d+\.\d+M|\d+K) (?:A–Z|modern) entries \+ (?:\d+\.\d+M|[\d.]+K) dialogue bigrams\*\*",
        f"**{ctx['tot_short_en']} modern entries + {ctx['bg_short_en']} dialogue bigrams**",
        s,
    )
    s = re.sub(
        r"<br/>(?:\d+\.\d+M|\d+K) mmap Lexicon & Surrounding Context LM",
        f"<br/>{ctx['tot_short_en']} mmap Lexicon & Surrounding Context LM",
        s,
    )
    s = re.sub(
        r"# Build permissive (?:\d+\.\d+M|\d+K) lexicons, adaptive icons & off-heap mmap binary dictionary",
        f"# Build permissive {ctx['tot_short_en']} lexicons, adaptive icons & off-heap mmap binary dictionary",
        s,
    )
    if ctx["apk_sha"]:
        s = re.sub(
            r"(APK SHA-256(?: 指纹)?[：:]\s*`)[0-9a-f]{64}(`)",
            rf"\g<1>{ctx['apk_sha']}\2",
            s,
        )

    if s != orig:
        p.write_text(s, encoding="utf-8")
        return True
    return False


def sync_website_index(ctx: dict[str, str]) -> bool:
    p = REPO_ROOT / "website/index.html"
    if not p.exists():
        return False
    orig = p.read_text(encoding="utf-8")
    s = orig

    s = re.sub(
        r'(<meta name="description" content="[^"]*?)\b[\d,]+-word mmap CN/EN mixed lattice',
        rf"\g<1>{ctx['tot_cnt']}-word mmap CN/EN mixed lattice",
        s,
    )
    s = re.sub(
        r"with a [\d,]+-word off-heap mmap lexicon",
        f"with a {ctx['tot_cnt']}-word off-heap mmap lexicon",
        s,
    )
    s = re.sub(
        r"\b(?:291K|\d+\.\d+M|\d{3}K) (bilingual mmap lexicon|mmap lexicon|bilingual lexicon)",
        rf"{ctx['tot_short_en']} \1",
        s,
    )
    s = must_sub(r'"softwareVersion":\s*"[^"]+"', f'"softwareVersion": "{ctx["ver"]}"', s, "index.html softwareVersion")
    s = must_sub(r'"datePublished":\s*"[^"]+"', f'"datePublished": "{ctx["rel_date"]}"', s, "index.html datePublished")
    s = must_sub(r'"fileSize":\s*"[^"]+"', f'"fileSize": "{ctx["apk_size_mb"]}"', s, "index.html fileSize")
    s = must_sub(r'"downloadUrl":\s*"[^"]+"', f'"downloadUrl": "{ctx["versioned_url"]}"', s, "index.html downloadUrl")
    s = must_sub(r'"releaseNotes":\s*"[^"]+"', f'"releaseNotes": "{ctx["release_tag_url"]}"', s, "index.html releaseNotes")

    s = re.sub(
        r"\([\d,]+ Chinese entries, [\d,]+ English entries, and [\d,]+ bigrams\)",
        f"({ctx['cn_cnt']} Chinese entries, {ctx['en_cnt']} English entries, and {ctx['bg_cnt']} bigrams)",
        s,
    )
    s = re.sub(
        r'(<span class="[^"]*" data-lexicon-total>)[^<]+(</span>)',
        rf"\g<1>{ctx['tot_cnt']}\2",
        s,
    )
    s = re.sub(
        r"MappedByteBuffer packs [\d,]+ Chinese entries, [\d,]+ English entries, and [\d,]+ spoken bigrams",
        f"MappedByteBuffer packs {ctx['cn_cnt']} Chinese entries, {ctx['en_cnt']} English entries, and {ctx['bg_cnt']} spoken bigrams",
        s,
    )

    s = must_sub(
        r'(<a\b[^>]*\bdata-download-apk\b[^>]*\bhref=")[^"]+(")',
        rf"\g<1>{ctx['versioned_url']}\2",
        s,
        "index.html data-download-apk hrefs",
    )
    s = must_sub(
        r'(<span\b[^>]*\bdata-release-badge\b[^>]*>)v[^<]+(</span>)',
        rf"\g<1>v{ctx['ver']}\2",
        s,
        "index.html release version badges",
    )
    s = must_sub(
        r'(<(?:dd|span)\b[^>]*\bdata-release-artifact\b[^>]*>)[^<]+(</(?:dd|span)>)',
        rf"\g<1>{ctx['apk_name']} ({ctx['apk_size_mb']})\2",
        s,
        "index.html artifact labels",
    )
    if ctx["apk_sha"]:
        s = must_sub(
            r'(<(?:dd|span)\b[^>]*\bdata-apk-sha256\b[^>]*>)[^<]+(</(?:dd|span)>)',
            rf"\g<1>{ctx['apk_sha']}\2",
            s,
            "index.html apk sha256 row",
        )
    s = must_sub(
        r'(<a\b[^>]*\bdata-release-dl-full\b[^>]*>[\s\S]*?)Download v[^<]+ APK([\s\S]*?</a>)',
        rf"\g<1>Download v{ctx['ver']} APK\2",
        s,
        "index.html primary download label",
    )

    validate_website_css_imports(ctx["ver_code"])

    for rel_path, pattern, label in [
        ("website/tokens.css", r"(\./tokens\.css\?v=)[0-9a-zA-Z_-]+", "index.html tokens.css asset hash"),
        ("website/base.css", r"(\./base\.css\?v=)[0-9a-zA-Z_-]+", "index.html base.css asset hash"),
        ("website/styles.css", r"(\./styles\.css\?v=)[0-9a-zA-Z_-]+", "index.html styles.css asset hash"),
        ("website/assets/web_lexicon.js", r"(\./assets/web_lexicon\.js\?v=)[0-9a-zA-Z_-]+", "index.html web_lexicon.js asset hash"),
        ("website/app.js", r"(\./app\.js\?v=)[0-9a-zA-Z_-]+", "index.html app.js asset hash"),
    ]:
        token = asset_version_token(rel_path, ctx["ver_code"])
        s = must_sub(pattern, rf"\g<1>{token}", s, label)

    if s != orig:
        p.write_text(s, encoding="utf-8")
        return True
    return False


def sync_website_app_js(ctx: dict[str, str]) -> bool:
    p = REPO_ROOT / "website/app.js"
    if not p.exists():
        return False
    orig = p.read_text(encoding="utf-8")
    s = orig

    s = re.sub(
        r"Off-heap mmap lookup \([\d,]+ ZH \+ [\d,]+ EN\)",
        f"Off-heap mmap lookup ({ctx['cn_cnt']} ZH + {ctx['en_cnt']} EN)",
        s,
    )
    s = re.sub(
        r"const FALLBACK_VERSION = '[^']+';",
        f"const FALLBACK_VERSION = '{ctx['ver']}';",
        s,
    )
    s = re.sub(
        r"const FALLBACK_APK_URL = '[^']+';",
        f"const FALLBACK_APK_URL = '{ctx['versioned_url']}';",
        s,
    )

    if s != orig:
        p.write_text(s, encoding="utf-8")
        return True
    return False


def sync_llms_txt(ctx: dict[str, str]) -> bool:
    p = REPO_ROOT / "website/llms.txt"
    if not p.exists():
        return False
    orig = p.read_text(encoding="utf-8")
    s = orig

    s = must_sub(
        r"- Latest release \(`v[\d.]+`, \d{4}-\d{2}-\d{2}\): https://github\.com/[^/\s]+/[^/\s]+/releases/latest",
        f"- Latest release (`v{ctx['ver']}`, {ctx['rel_date']}): https://github.com/{REPO_SLUG}/releases/latest",
        s,
        "llms.txt latest release",
    )
    s = must_sub(
        r"- Direct APK download \(`[^`]+`\): https://github\.com/[^\n]+",
        f"- Direct APK download (`{ctx['apk_size_mb']}`): {ctx['versioned_url']} (permanent latest alias: {ctx['latest_alias_url']})",
        s,
        "llms.txt direct download",
    )
    s = re.sub(r"Off-Heap `mmap` (?:291K|\d+\.\d+M|\d+K) Bilingual Lattice", f"Off-Heap `mmap` {ctx['tot_short_en']} Bilingual Lattice", s)
    s = re.sub(
        r"with [\d,]+ Chinese entries, [\d,]+ English entries, and [\d,]+ FNV-1a bigrams",
        f"with {ctx['cn_cnt']} Chinese entries, {ctx['en_cnt']} English entries, and {ctx['bg_cnt']} FNV-1a bigrams",
        s,
    )

    if s != orig:
        p.write_text(s, encoding="utf-8")
        return True
    return False


def sync_llms_full_txt(ctx: dict[str, str]) -> bool:
    p = REPO_ROOT / "website/llms-full.txt"
    if not p.exists():
        return False
    orig = p.read_text(encoding="utf-8")
    s = orig

    s = must_sub(
        r"- \*\*Latest Release\*\*: `v[\d.]+` \(published \d{4}-\d{2}-\d{2}\)",
        f"- **Latest Release**: `v{ctx['ver']}` (published {ctx['rel_date']})",
        s,
        "llms-full.txt latest release",
    )
    s = must_sub(
        r"- \*\*Download URL\*\*: https://github\.com/[^\n]+",
        f"- **Download URL**: {ctx['versioned_url']} (`{ctx['apk_size_mb']}`, permanent latest alias: {ctx['latest_alias_url']})",
        s,
        "llms-full.txt download url",
    )
    if ctx["apk_sha"]:
        s = re.sub(
            r"- \*\*APK SHA-256\*\*: `[0-9a-f]{64}`",
            f"- **APK SHA-256**: `{ctx['apk_sha']}`",
            s,
        )
    s = re.sub(
        r"packing \*\*[\d,]+ Chinese entries\*\*, \*\*[\d,]+ English entries\*\*, and \*\*[\d,]+ sorted 64-bit FNV-1a Mandarin bigrams\*\*(?: \(`[\d,]+` total permissive entries\))?",
        f"packing **{ctx['cn_cnt']} Chinese entries**, **{ctx['en_cnt']} English entries**, and **{ctx['bg_cnt']} sorted 64-bit FNV-1a Mandarin bigrams** (`{ctx['tot_cnt']}` total permissive entries)",
        s,
    )

    if s != orig:
        p.write_text(s, encoding="utf-8")
        return True
    return False


def sync_sitemap(ctx: dict[str, str]) -> bool:
    p = REPO_ROOT / "website/sitemap.xml"
    if not p.exists():
        return False
    orig = p.read_text(encoding="utf-8")
    if "<lastmod>" in orig:
        s = re.sub(r"<lastmod>[^<]+</lastmod>", f"<lastmod>{ctx['rel_date']}</lastmod>", orig)
    else:
        s = orig.replace("</loc>", f"</loc><lastmod>{ctx['rel_date']}</lastmod>", 1)
    if s != orig:
        p.write_text(s, encoding="utf-8")
        return True
    return False


def main() -> int:
    ctx = resolve_release_context()
    changed = []
    for name, fn in [
        ("README.md", sync_readme),
        ("website/app.js", sync_website_app_js),
        ("website/index.html", sync_website_index),
        ("website/llms.txt", sync_llms_txt),
        ("website/llms-full.txt", sync_llms_full_txt),
        ("website/sitemap.xml", sync_sitemap),
    ]:
        if fn(ctx):
            changed.append(name)
    print(
        f"[ci_sync_docs_and_website] Synced target=v{ctx['ver']} ({ctx['apk_size_mb']}, "
        f"lexicon={ctx['tot_cnt']}, bigrams={ctx['bg_cnt']}). Modified files ({len(changed)}): {changed}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
