# T159: checks the license texts that ThirdParty.txt cites.
#
# Checks, all offline by default:
#   1. every "licenses/..." path cited in ThirdParty.txt exists (a file, or a
#      non-empty folder when the path ends with "/");
#   2. ThirdParty.txt has no "to be added" placeholder left;
#   3. every text added by T159 (and, later, by the tasks that bring new
#      third-party content with their texts: T136, pdf.js) is cited (by its own
#      path or by its folder) and still hashes to the sha256 recorded when it
#      was copied from its source (sha256 of the LF-normalized bytes, as git
#      stores the file).
# With --fetch, it also downloads every source again and checks that the source
# still hashes to the recorded value and that the copy in licenses/ equals it.
# The W3C text comes from the Eclipse Orbit bundle that the RCP product ships;
# that source is read from the local Tycho p2 cache (~/.m2) and transcoded from
# ISO-8859-1 to UTF-8, as it was when copied. The texts of the Leaflet core and of
# GoogleMutant (T137) come from their npm packages (a "tgz:" source: the package is
# downloaded once and the entry read from it); the GoogleMutant text is a composite
# source, a tuple of parts joined by a line feed, whose second part is a range of
# lines of a file of the package ("#L<first>-L<last>", each line ended by a line
# feed). The pdf.js texts (T136) come from the
# release zip of pdf.js (a "zip:" source: the zip is downloaded once and the entry
# read from it).
#
# Files under licenses/ that ThirdParty.txt does not cite are listed as notes
# (most predate T159); they do not fail the check.
#
# Run from the repo root with:
#   python specs/004-rcp-gui-migration/tools/t159_check_license_paths.py [--fetch]
# Exit status: 0 when every check passes, 1 otherwise.
import argparse
import base64
import hashlib
import io
import os
import re
import sys
import tarfile
import urllib.request
import zipfile

THIRD_PARTY = "ThirdParty.txt"
LICENSES = "licenses"

# A cited path: "licenses/" (not inside a URL such as
# "https://creativecommons.org/licenses/by/3.0/"), optional folders, then an
# optional file name that may contain single spaces ("licenses/Apache 2.0.txt")
# and ends with a known extension. The shortest name that ends with the
# extension wins, so "licenses/LGPL 3.txt and licenses/GPL 3.txt" yields two paths.
PATH_RE = re.compile(
    r"(?<![\w/.])licenses/(?:[\w.+\-]+/)*"
    r"(?:[\w+\-][\w.+\-]*(?: [\w.+\-]+)*?\.(?:txt|html|md)(?!\w))?")

BYTEDECO = "https://raw.githubusercontent.com/bytedeco/javacpp-presets/1.5.14/ffmpeg/"
RAW_GITHUB = "https://raw.githubusercontent.com/"
ORBIT_JAR = ("p2/osgi/bundle/org.eclipse.orbit.xml-apis-ext/1.0.0.v20230923-0644/"
             "org.eclipse.orbit.xml-apis-ext-1.0.0.v20230923-0644.jar")
# T136: the release zip of the pdf.js legacy build that iped.rcp.viewers ships in
# web/vendor/pdfjs (sha256 55138aa33b5f1f6f68809895338b947f395f344eb6381d424b2420d6daa6a844)
PDFJS_ZIP = ("zip:https://github.com/mozilla/pdf.js/releases/download/v6.5.438/"
             "pdfjs-6.5.438-legacy-dist.zip")
# T137: the npm packages of the Leaflet core and of GoogleMutant that iped.rcp.specialized
# embeds in iped/rcp/specialized/map/vendor/ (tarball sha512 integrity as published:
# leaflet-1.9.4.tgz nxS1ynzJOmOlHp+iL3FyWqK89GtNL8U8rvlMOsQdTTssxZwCXh8N2NB3GDQOL+YR3XnWyZAxwQixURb+FA74PA==,
# leaflet.gridlayer.googlemutant-0.15.0.tgz
# kA5jCOBhCPigyue6YpZMhXMVYA1hM2pDIaJ6u0wSSiSZ2TQ4kZfKuhwkIexcadJfs0BP4FyhZIDZC7hmTlvjOA==)
NPM_LEAFLET = "tgz:https://registry.npmjs.org/leaflet/-/leaflet-1.9.4.tgz"
NPM_GOOGLEMUTANT = ("tgz:https://registry.npmjs.org/leaflet.gridlayer.googlemutant/-/"
                    "leaflet.gridlayer.googlemutant-0.15.0.tgz")

# Texts added by T159: (path under licenses/, source, sha256 of the source,
# sha256 of the LF-normalized copy). A source is a URL, a gitiles URL ending in
# "?format=TEXT" (base64 body), "p2jar:<jar under ~/.m2/repository>!<entry>" or
# "zip:<URL of a zip>!<entry>".
T159_TEXTS = [
    # bytedeco/javacpp-presets tag 1.5.14 (commit d57d8a28635211e174df378611cb1952f751c943)
    ("FFmpeg-JavaCPP/LICENSE.zlib", BYTEDECO + "LICENSE.zlib",
     "869eb3d36a15cafdfe779a28bbac8814967cb0afead1f1ccc3e3bc7375ee2932", None),
    ("FFmpeg-JavaCPP/COPYING.lame", BYTEDECO + "COPYING.lame",
     "bfe4a52dc4645385f356a8e83cc54216a293e3b6f1cb4f79f5fc0277abf937fd", None),
    ("FFmpeg-JavaCPP/LICENSE.lame", BYTEDECO + "LICENSE.lame",
     "7a40cbd8818c57e5285e83c772a459a996d1662c824a879836b97b473c07cae4", None),
    ("FFmpeg-JavaCPP/COPYING.speex", BYTEDECO + "COPYING.speex",
     "671bb5d8fd3c6b05a2e831d90f978ac27965c92bd8ea6d16b3df76e3440c0e9f", None),
    ("FFmpeg-JavaCPP/COPYING.opus", BYTEDECO + "COPYING.opus",
     "8338ce8d922bb4416ce3dd1e5680173332435e3f0755007ac7801ccd674fe682", None),
    ("FFmpeg-JavaCPP/LICENSE.opencore-amr", BYTEDECO + "LICENSE.opencore-amr",
     "8b3f1762349248d444ab9acbafe73941254e36e1064954da56bb9ddbd5873ddb", None),
    ("FFmpeg-JavaCPP/COPYING.vo-amrwbenc", BYTEDECO + "COPYING.vo-amrwbenc",
     "8b3f1762349248d444ab9acbafe73941254e36e1064954da56bb9ddbd5873ddb", None),
    ("FFmpeg-JavaCPP/LICENSE.openssl", BYTEDECO + "LICENSE.openssl",
     "7d5450cb2d142651b8afa315b5f238efc805dad827d91ba367d8516bc9d49e7a", None),
    ("FFmpeg-JavaCPP/LICENSE.openh264", BYTEDECO + "LICENSE.openh264",
     "dd5c1c9668512530fa5a96e4c29ac4033d70a7eeb0eed7a42fddb6dd794ebdbb", None),
    ("FFmpeg-JavaCPP/LICENSE.libvpx", BYTEDECO + "LICENSE.libvpx",
     "8267348d5af1262c11d1a08de2f5afc77457755f1ac658627dd9acf71011d615", None),
    ("FFmpeg-JavaCPP/LICENSE.freetype", BYTEDECO + "LICENSE.freetype",
     "c85e842b7ff04d95dab7d68e812773de0f8b67940e5449d35b42c66eb0f619fe", None),
    ("FFmpeg-JavaCPP/Copyright.libxml2", BYTEDECO + "Copyright.libxml2",
     "c5c63674f8a83c4d2e385d96d1c670a03cb871ba2927755467017317878574bd", None),
    ("FFmpeg-JavaCPP/LICENSE.srt", BYTEDECO + "LICENSE.srt",
     "fab3dd6bdab226f1c08630b1dd917e11fcb4ec5e1e020e2c16f83a0a13863e85", None),
    ("FFmpeg-JavaCPP/COPYING.libwebp", BYTEDECO + "COPYING.libwebp",
     "5aec868f669e384a22372a4e8a1a6cd7d44c64cd451f960ca69cc170d1e13acf", None),
    ("FFmpeg-JavaCPP/LICENSE.mfx", BYTEDECO + "LICENSE.mfx",
     "f03bff2bd2f916104d12d50caeaab41875086943ea8b88983eafa5d84890593c", None),
    ("FFmpeg-JavaCPP/COPYRIGHT.nvcodec", BYTEDECO + "COPYRIGHT.nvcodec",
     "31c9c08e57b08e1928186662883930824ac22b532ed6e1712e06a41d98afc06b", None),
    ("FFmpeg-JavaCPP/COPYING.libva", BYTEDECO + "COPYING.libva",
     "c86a782ee845b52472dae9b9d79fb915d333628ac0efe49cdce63644814931de", None),
    # libaom v3.14.1 (commit 03087864cf4bea6abb0d28f95cf7843511413d8f)
    ("FFmpeg-JavaCPP/LICENSE.aom",
     "https://aomedia.googlesource.com/aom/+/refs/tags/v3.14.1/LICENSE?format=TEXT",
     "4764a286d8b2faeaf42f4418e7d7a28d58fc8fd4d00a3d0a7f44b0a4099de7f2", None),
    ("FFmpeg-JavaCPP/PATENTS.aom",
     "https://aomedia.googlesource.com/aom/+/refs/tags/v3.14.1/PATENTS?format=TEXT",
     "661fb8e504744e95587b556b94a58343448300606a41bea8c7a9b97125696e61", None),
    # SVT-AV1 v4.2.0 (commit 9292ec8e32bce26f781f277ec8739b53426c4300)
    ("FFmpeg-JavaCPP/LICENSE.svt-av1",
     "https://gitlab.com/AOMediaCodec/SVT-AV1/-/raw/v4.2.0/LICENSE.md",
     "0acc2fcb27472bdc9aaf8b71f37055bbdac4f54671b7d922f241bd7fcd0dd3e6", None),
    ("FFmpeg-JavaCPP/PATENTS.svt-av1",
     "https://gitlab.com/AOMediaCodec/SVT-AV1/-/raw/v4.2.0/PATENTS.md",
     "20678ab10402659106dc4c147c97b2a6e94b5c0695415e15a8f195ebc3547922", None),
    # HarfBuzz 14.3.0 (commit 4c2aa804671d7276e8a0eb95da07202ead05c843)
    ("FFmpeg-JavaCPP/COPYING.harfbuzz", RAW_GITHUB + "harfbuzz/harfbuzz/14.3.0/COPYING",
     "ba8f810f2455c2f08e2d56bb49b72f37fcf68f1f4fade38977cfd7372050ad64", None),
    ("FFmpeg-JavaCPP/COPYING.harfbuzz-ms-use",
     RAW_GITHUB + "harfbuzz/harfbuzz/14.3.0/src/ms-use/COPYING",
     "c2cfccb812fe482101a8f04597dfc5a9991a6b2748266c47ac91b6a5aae15383", None),
    # zimg release-3.0.6 (commit f819b14e8f39d1282400b0d9543e8ef73c1b2bbd)
    ("FFmpeg-JavaCPP/COPYING.zimg", RAW_GITHUB + "sekrit-twc/zimg/release-3.0.6/COPYING",
     "7637386b5f81e8a719ca336233149005e5fa28b5e6054ea7b67de49355b0ad40", None),
    # libdrm of the Linux jar: Ubuntu 22.04 package 2.4.113-2~ubuntu0.22.04.1
    ("FFmpeg-JavaCPP/LICENSE.libdrm",
     "https://changelogs.ubuntu.com/changelogs/pool/main/libd/libdrm/"
     "libdrm_2.4.113-2~ubuntu0.22.04.1/copyright",
     "512c9a57fd8b449aa157351da9df07bf8e19f767e496a72205a4020268ddb2e0", None),
    # MinGW-w64 winpthreads, tag v13.0.0
    ("FFmpeg-JavaCPP/COPYING.winpthreads",
     "https://sourceforge.net/p/mingw-w64/mingw-w64/ci/v13.0.0/tree/"
     "mingw-w64-libraries/winpthreads/COPYING?format=raw",
     "63263614cdd29f2f93cba85e992f041b31f9fc7b4033692f31269489a8a1b177", None),
    # Orbit bundle shipped in ui/plugins; ISO-8859-1 source, UTF-8 copy
    ("W3C.txt", "p2jar:" + ORBIT_JAR + "!about_files/org.w3c.dom.smil/LICENSE.dom-software.txt",
     "24f9f907ccb380323af3b931fd8a3fce2417a25fc3272f1fd9d89e9512cce4a5",
     "25ee4407f1287d223918d8a120ff58a59271196e6921c69f6a44f6fd1e3db87b"),
    # top-level copies of the MPL 2.0 (SRT) and GNU Library GPL v2 (LAME) texts
    ("MPL 2.0.txt", BYTEDECO + "LICENSE.srt",
     "fab3dd6bdab226f1c08630b1dd917e11fcb4ec5e1e020e2c16f83a0a13863e85", None),
    ("LGPL 2.0.txt", BYTEDECO + "COPYING.lame",
     "bfe4a52dc4645385f356a8e83cc54216a293e3b6f1cb4f79f5fc0277abf937fd", None),
    # FreeType VER-2-14-3 (commit 0a0221a1347e2f1e07c395263540026e9a0aa7c7)
    ("FreeType.txt",
     "https://gitlab.freedesktop.org/freetype/freetype/-/raw/VER-2-14-3/docs/FTL.TXT",
     "5a5ee54c5001bbad1cdc1a57cc3dd4c42199b2da09d39c7ee41fab002d02967f", None),
    # Leaflet.GeometryUtil 0.10.2 (commit 8fcb8e38217fcbfd64b33dcad5710fbd6722a567)
    ("Leaflet.GeometryUtil.txt",
     RAW_GITHUB + "makinacorpus/Leaflet.GeometryUtil/0.10.2/LICENSE",
     "c92895532355dd43a7df67b0d102eabc8515074e1b7301cc68818cc8fb5dc70b", None),
    # leaflet-arrowheads v.1.4.0 (commit 91dfcc5628af5206131d76e00e6f63380ce296c8)
    ("leaflet-arrowheads.txt", RAW_GITHUB + "slutske22/leaflet-arrowheads/v.1.4.0/LICENSE",
     "b7d5ff152831ea2416c9cb5c0c2ce4194ca7bd6ab53ef2792abbafebf41427a3", None),
    # Kharon 0.1.6 (commit 88434ce7d2547f07ac2f7376809779cb8826ffb6)
    ("Kharon.txt", RAW_GITHUB + "filipesimoes/kharon/0.1.6/LICENSE",
     "77eb82a09f5abcdf0f09659c0161a8864239d3cab23a7c214870078c9737c8e1", None),
    # Open Iconic 1.1.1 icon license (commit 1d1e8885c5031874b32f4e480e371ce2b1c24144)
    ("Open Iconic.txt", RAW_GITHUB + "iconic/open-iconic/1.1.1/ICON-LICENSE",
     "b3f22ce84cba8df34011f5d420ec87ad75d7f91700f21cdc8589ee388594325e", None),
    # Creative Commons Attribution 3.0 Unported legal code
    ("CC BY 3.0.txt", "https://creativecommons.org/licenses/by/3.0/legalcode.txt",
     "e6bc9e9c474700b708f568bac9e5a8a9bcb2b1dad53442f5ba449fcb848b8e76", None),
    # lz4 lib/LICENSE at the lz4 submodule commit of lz4-java v1.14.1
    ("LZ4.txt", RAW_GITHUB + "lz4/lz4/aa4647fad575d01a874aaaadcdbe8e6a40e072f5/lib/LICENSE",
     "8b58c446121a109ccf32edc094bba3010a3d85e4ee3702950db55e4d3e87736c", None),
    # T136: the license texts of pdf.js 6.5.438 and of the third-party content of its
    # legacy dist, copied byte for byte from the release zip (the locales and four icons
    # of the dist are under the MPL 2.0, whose text is licenses/MPL 2.0.txt above)
    ("pdf.js/LICENSE", PDFJS_ZIP + "!LICENSE",
     "0d542e0c8804e39aa7f37eb00da5a762149dc682d7829451287e11b938e94594", None),
    ("pdf.js/LICENSE.cmaps", PDFJS_ZIP + "!web/cmaps/LICENSE",
     "aa92ab5a472974865a96fd4a4e9c13bb41bf6fe1b309cb6b8da48bc9e19839a2", None),
    ("pdf.js/LICENSE.iccs", PDFJS_ZIP + "!web/iccs/LICENSE",
     "286e4fd7b447330b2c88e23890e3cd0a9d38cb398d4a59cb247f578ccbda3213", None),
    ("pdf.js/LICENSE_FOXIT", PDFJS_ZIP + "!web/standard_fonts/LICENSE_FOXIT",
     "b578cdd2345840ada550bd12519533812320d5f1d21cf4c1c7e1b1b0a31c98b7", None),
    ("pdf.js/LICENSE_LIBERATION", PDFJS_ZIP + "!web/standard_fonts/LICENSE_LIBERATION",
     "d2c4d5b3e115a519cb58eb691aa64538397e2611f9ebe801392cf9667997e7dc", None),
    ("pdf.js/LICENSE_JBIG2", PDFJS_ZIP + "!web/wasm/LICENSE_JBIG2",
     "9e66b7f1b934a28b37f3bc4dac97915de1674271e79a0a88182a18ed9731b4d1", None),
    ("pdf.js/LICENSE_OPENJPEG", PDFJS_ZIP + "!web/wasm/LICENSE_OPENJPEG",
     "a6af136f3e15038a666b61f376612a07d9a4e48cb7c01adbf3e33b3f14ab49b6", None),
    ("pdf.js/LICENSE_PDFJS_JBIG2", PDFJS_ZIP + "!web/wasm/LICENSE_PDFJS_JBIG2",
     "aad3cce09842e00e9e11ad5e8fef8cc02fbc3a3768fe2f007443b9cee37aaee5", None),
    ("pdf.js/LICENSE_PDFJS_OPENJPEG", PDFJS_ZIP + "!web/wasm/LICENSE_PDFJS_OPENJPEG",
     "717fc62da03292dbb4dd0c8280bd4ce7bb8550dcf31d772bc93455fb50313425", None),
    ("pdf.js/LICENSE_PDFJS_QCMS", PDFJS_ZIP + "!web/wasm/LICENSE_PDFJS_QCMS",
     "508a77d2e7b51d98adeed32648ad124b7b30241a8e70b2e72c99f92d8e5874d1", None),
    ("pdf.js/LICENSE_QCMS", PDFJS_ZIP + "!web/wasm/LICENSE_QCMS",
     "36d847ae882f6574ebc72f56a4f354e4f104fde4a584373496482e97d52d31bc", None),
    # T137: the LICENSE of leaflet@1.9.4, byte for byte (CRLF in the package; the copy is
    # stored with LF, so its hash is the one of the LF-normalized source)
    ("Leaflet.txt", NPM_LEAFLET + "!package/LICENSE",
     "53e8dc25862014e4324741ca18fbe3611e11d42ef69f59f86ea8c5389647d4cb",
     "bbc959aaef7488b38942e7f05cfd1244351f8bce54261951ea17dd7cf60f894b"),
    # T137: the LICENSE of leaflet.gridlayer.googlemutant@0.15.0 (Beerware), a blank line
    # and the MIT notice of js-lru from the header of its dist/Leaflet.GoogleMutant.js
    ("Leaflet.GridLayer.GoogleMutant.txt",
     (NPM_GOOGLEMUTANT + "!package/LICENSE",
      NPM_GOOGLEMUTANT + "!package/dist/Leaflet.GoogleMutant.js#L23-L43"),
     "c186620b741660eaef7a1a494b3bd748598ed0386d42a38edb7edea04c098b4c", None),
]


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def lf(data):
    """The bytes as git stores a text file: LF line endings."""
    return data.replace(b"\r\n", b"\n")


def read_bytes(path):
    with open(path, "rb") as f:
        return f.read()


def cited_paths(text):
    """Returns (line number, path) for every licenses/ path cited in the text.

    Wrapped lines are joined with one space first, so a file name that a line
    break splits ("licenses/MPL" + newline + "2.0.txt") is still found."""
    found = []
    line_starts = [0] + [m.end() for m in re.finditer("\n", text)]
    flat = []
    offsets = []
    for i, ch in enumerate(text):
        if ch in "\r\n":
            if flat and flat[-1] != " ":
                flat.append(" ")
                offsets.append(i)
            continue
        if ch == " " and flat and flat[-1] == " ":
            continue
        flat.append(ch)
        offsets.append(i)
    flat = "".join(flat)
    for m in PATH_RE.finditer(flat):
        pos = offsets[m.start()]
        line = sum(1 for s in line_starts if s <= pos)
        found.append((line, m.group(0)))
    return found


ZIP_CACHE = {}
TGZ_CACHE = {}


def fetch(source):
    """Downloads (or reads, for p2jar:) the bytes of a source."""
    if isinstance(source, tuple):
        parts = []
        for part in source:
            data, skipped = fetch(part)
            if skipped:
                return None, skipped
            parts.append(data)
        return b"\n".join(parts), None
    if "#L" in source:
        source, lines = source.split("#L", 1)
        first, last = (int(n) for n in lines.split("-L", 1))
        data, skipped = fetch(source)
        if skipped:
            return None, skipped
        return b"\n".join(data.split(b"\n")[first - 1:last]) + b"\n", None
    if source.startswith("tgz:"):
        url, entry = source[len("tgz:"):].split("!", 1)
        if url not in TGZ_CACHE:
            request = urllib.request.Request(url, headers={"User-Agent": "license-text-check/1.0"})
            with urllib.request.urlopen(request, timeout=120) as response:
                TGZ_CACHE[url] = response.read()
        with tarfile.open(fileobj=io.BytesIO(TGZ_CACHE[url]), mode="r:gz") as tar:
            member = tar.extractfile(entry)
            if member is None:
                raise IOError("not a file in the package: " + entry)
            return member.read(), None
    if source.startswith("zip:"):
        url, entry = source[len("zip:"):].split("!", 1)
        if url not in ZIP_CACHE:
            request = urllib.request.Request(url, headers={"User-Agent": "license-text-check/1.0"})
            with urllib.request.urlopen(request, timeout=120) as response:
                ZIP_CACHE[url] = response.read()
        with zipfile.ZipFile(io.BytesIO(ZIP_CACHE[url])) as z:
            return z.read(entry), None
    if source.startswith("p2jar:"):
        jar, entry = source[len("p2jar:"):].split("!", 1)
        path = os.path.join(os.path.expanduser("~"), ".m2", "repository", *jar.split("/"))
        if not os.path.isfile(path):
            return None, "jar not in the local p2 cache (build the RCP reactor first): " + path
        with zipfile.ZipFile(path) as z:
            return z.read(entry), None
    request = urllib.request.Request(source, headers={"User-Agent": "license-text-check/1.0"})
    with urllib.request.urlopen(request, timeout=60) as response:
        data = response.read()
    if source.endswith("?format=TEXT"):
        data = base64.b64decode(data)
    return data, None


def main():
    parser = argparse.ArgumentParser(
        description="Checks the licenses/ paths cited in ThirdParty.txt and the T159 texts.")
    parser.add_argument("--fetch", action="store_true",
                        help="download every T159 source again and compare")
    args = parser.parse_args()
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    if not os.path.isfile(THIRD_PARTY) or not os.path.isdir(LICENSES):
        print("run from the repo root (ThirdParty.txt and licenses/ not found)")
        return 1

    errors = []
    text = read_bytes(THIRD_PARTY).decode("utf-8")

    # 1. cited paths exist
    cited = cited_paths(text)
    cited_set = set()
    for line, path in cited:
        cited_set.add(path)
        if path.endswith("/"):
            ok = os.path.isdir(path) and any(os.scandir(path))
        else:
            ok = os.path.isfile(path)
        if path == "licenses/":
            errors.append(f"{THIRD_PARTY}:{line}: bare 'licenses/' reference")
        elif not ok:
            errors.append(f"{THIRD_PARTY}:{line}: cited path does not exist: {path}")
    print(f"cited licenses/ paths: {len(cited)} ({len(cited_set)} distinct)")

    # 2. no placeholder left
    for number, line in enumerate(text.splitlines(), 1):
        if "to be added" in line.lower():
            errors.append(f"{THIRD_PARTY}:{number}: placeholder left: {line.strip()}")

    # 3. T159 texts: cited, valid UTF-8, hash recorded at copy time
    for dest, source, source_sha, copy_sha in T159_TEXTS:
        path = LICENSES + "/" + dest
        folder = path.rsplit("/", 1)[0] + "/"
        if path not in cited_set and folder not in cited_set:
            errors.append(f"{path}: not cited in {THIRD_PARTY}")
        if not os.path.isfile(path):
            errors.append(f"{path}: missing")
            continue
        data = lf(read_bytes(path))
        if data.startswith(b"\xef\xbb\xbf"):
            errors.append(f"{path}: has a UTF-8 BOM")
        try:
            data.decode("utf-8")
        except UnicodeDecodeError as e:
            errors.append(f"{path}: not UTF-8 ({e})")
        expected = copy_sha or source_sha
        if sha256(data) != expected:
            errors.append(f"{path}: sha256 {sha256(data)} differs from the recorded {expected}")
    print(f"T159 texts checked: {len(T159_TEXTS)} (with the T136 texts of pdf.js and the T137 texts of the map)")

    # 4. optional: sources again
    if args.fetch:
        for dest, source, source_sha, copy_sha in T159_TEXTS:
            path = LICENSES + "/" + dest
            try:
                data, skipped = fetch(source)
            except Exception as e:  # network errors are reported, not raised
                errors.append(f"{path}: cannot fetch {source}: {e}")
                continue
            if skipped:
                print(f"skipped {path}: {skipped}")
                continue
            if sha256(data) != source_sha:
                errors.append(f"{path}: source now hashes to {sha256(data)}, recorded {source_sha}")
                continue
            # the W3C text was transcoded from ISO-8859-1 when copied; every other copy is
            # byte for byte (the comparison is on LF-normalized bytes)
            transcoded = copy_sha is not None and isinstance(source, str) and source.startswith("p2jar:")
            expected_copy = data.decode("iso-8859-1").encode("utf-8") if transcoded else data
            if not os.path.isfile(path):
                continue  # already reported as missing
            if lf(read_bytes(path)) != lf(expected_copy):
                errors.append(f"{path}: differs from its source {source}")
            else:
                print(f"source ok: {path}")

    # notes: files under licenses/ that ThirdParty.txt does not cite
    uncited = []
    for base, _dirs, files in os.walk(LICENSES):
        for name in files:
            path = os.path.join(base, name).replace(os.sep, "/")
            if path not in cited_set and path.rsplit("/", 1)[0] + "/" not in cited_set:
                uncited.append(path)
    for path in sorted(uncited):
        print(f"note: not cited by path in {THIRD_PARTY}: {path}")

    for error in errors:
        print("ERROR " + error)
    print("FAILED" if errors else "OK")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
