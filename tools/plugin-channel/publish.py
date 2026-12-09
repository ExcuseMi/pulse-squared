#!/usr/bin/env python3
"""Build and sign the official JS plugin channel from plugins-js/, or the watch definitions channel, and publish it.

Usage: publish.py [--definitions] [--github | --out DIR] [--key PEM]
  --definitions  the watch definitions (app/src/main/assets/definitions/watch-families.json) instead of the plugins
  --github       the public channels: the plugins as one new release of ExcuseMi/pulse-squared-official-plugins
                 (gh CLI; its assets index.json, index.json.sig and the zips, read through releases/latest/download/),
                 the definitions into channel/definitions/ of this repository (commit and push it: the app reads it
                 from raw.githubusercontent.com)
  --out DIR      write the channel into DIR (default: the testing server over ssh, see below)
  --key PEM      the channel's private key (default: PULSESQUARED_CHANNEL_KEY or pulsesquared.channelKey)

Settings kept out of the repo, from the environment or local.properties at the repository root:
  PULSESQUARED_CHANNEL_KEY / pulsesquared.channelKey  the private key's path (~ is expanded)
  PULSESQUARED_CHANNEL_SSH / pulsesquared.channelSsh  host:folder of the testing server's web root (plugins/ and
                                                      definitions/ go under it); needed without --github or --out

Each folder of plugins-js/ with manifest.yaml (a plugin) or pack.yaml (a pack) becomes <id>-<version>.zip (sorted
entries, fixed times: the same files give the same zip). index.json names each zip with its sha256; index.json.sig is
the ECDSA P-256 / SHA-256 signature of index.json, base64 (Channels.kt verifies it). Refused: a key that is not the
one the app knows (Channels.OFFICIAL_KEY), an output that does not verify. The zips go up first, the index last.

The definitions channel is index.json {"kind": "watch-definitions", "version", "url", "sha256"} naming
watch-families-<version>.json, signed the same way (DefinitionsUpdate.kt reads it). Refused: a file without
schema, kind or version.
"""
import argparse, base64, hashlib, io, json, os, re, shlex, subprocess, sys, tempfile, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SRC = os.path.join(ROOT, "plugins-js")
CHANNELS_KT = os.path.join(ROOT, "plugins/jsruntime/src/main/java/io/github/excusemi/pulsesquared/plugin/jsruntime/Channels.kt")
DEFS = os.path.join(ROOT, "app/src/main/assets/definitions/watch-families.json")
PLUGINS_REPO = "ExcuseMi/pulse-squared-official-plugins"
DEFS_GITHUB = os.path.join(ROOT, "channel", "definitions")


def local_setting(env, prop):
    """[env] from the environment, else [prop] from local.properties at the repository root, else None."""
    if os.environ.get(env):
        return os.environ[env]
    try:
        for line in open(os.path.join(ROOT, "local.properties")):
            k, sep, v = line.partition("=")
            if sep and k.strip() == prop:
                return v.strip() or None
    except OSError:
        pass
    return None


def die(msg):
    print("refused: " + msg, file=sys.stderr)
    sys.exit(2)


def field(text, name):
    """A top-level text field of a manifest: plain, quoted, or a block (">", ">-", "|") over the indented lines below."""
    m = re.search(r"(?m)^" + name + r":[ \t]*(.*?)[ \t]*$", text)
    if not m:
        return None
    value = m.group(1)
    if value[:1] in (">", "|"):
        lines = []
        for line in text[m.end():].splitlines()[1:]:
            if line.strip() and not line[:1].isspace():
                break
            lines.append(line.strip())
        joined = ("\n" if value[0] == "|" else " ").join(lines).strip()
        return re.sub(r" {2,}", " ", joined) if value[0] == ">" else joined
    return value.strip().strip("'\"") or None


def build_zip(folder):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for base, dirs, files in os.walk(folder):
            dirs.sort()
            for f in sorted(files):
                if f.startswith("."):
                    continue
                path = os.path.join(base, f)
                info = zipfile.ZipInfo(os.path.relpath(path, folder).replace(os.sep, "/"), date_time=(1980, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                info.external_attr = 0o644 << 16
                z.writestr(info, open(path, "rb").read())
    return out.getvalue()


def openssl(*args, data=None):
    return subprocess.run(["openssl", *args], input=data, check=True, capture_output=True).stdout


def first_manifest(folder):
    """The spi of a pack: the manifest.yaml of its first plugin folder."""
    for d in sorted(os.listdir(folder)):
        m = os.path.join(folder, d, "manifest.yaml")
        if os.path.isfile(m):
            return open(m).read()
    return ""


def check_key(key):
    known = re.search(r'OFFICIAL_KEY = "([^"]+)"', open(CHANNELS_KT).read()).group(1)
    have = base64.b64encode(openssl("ec", "-in", key, "-pubout", "-outform", "DER")).decode()
    if have != known:
        die("the key is not the official channel's (Channels.OFFICIAL_KEY)")


def sign(index, key):
    """index.json.sig for [index], verified with the public half before it goes out."""
    with tempfile.NamedTemporaryFile() as f:
        f.write(index); f.flush()
        sig = base64.b64encode(openssl("dgst", "-sha256", "-sign", key, f.name)).decode() + "\n"
        with tempfile.NamedTemporaryFile() as pub, tempfile.NamedTemporaryFile() as s:
            pub.write(openssl("ec", "-in", key, "-pubout")); pub.flush()
            s.write(base64.b64decode(sig)); s.flush()
            if b"Verified OK" not in openssl("dgst", "-sha256", "-verify", pub.name, "-signature", s.name, f.name):
                die("the signature does not verify")
    return sig


def release(files, summary):
    """[files] (name, bytes) as the assets of one new release of the official plugins repository (gh uploads them all
    before the release is published, so latest/download/ never points at a half-made one)."""
    import time
    tag = "channel-" + time.strftime("%Y%m%d-%H%M%S", time.gmtime())
    with tempfile.TemporaryDirectory() as t:
        paths = []
        for n, d in files:
            open(os.path.join(t, n), "wb").write(d)
            paths.append(os.path.join(t, n))
        subprocess.run(["gh", "release", "create", tag, "--repo", PLUGINS_REPO, "--title", "Plugin channel " + tag[8:],
                        "--notes", summary, "--latest", *paths], check=True)
    print("released %s on %s" % (tag, PLUGINS_REPO))


def write(files, out, www):
    """[files] (name, bytes) into [out], or into [www] under the server's web root, in order, each by an atomic rename."""
    if out:
        os.makedirs(out, exist_ok=True)
        for n, d in files:
            open(os.path.join(out, n), "wb").write(d)
        return
    target = local_setting("PULSESQUARED_CHANNEL_SSH", "pulsesquared.channelSsh")
    if not target or ":" not in target:
        die("no server: set PULSESQUARED_CHANNEL_SSH or pulsesquared.channelSsh (host:folder), or use --out / --github")
    host, root = target.split(":", 1)
    www = root.rstrip("/") + "/" + www
    subprocess.run(["ssh", host, "mkdir -p " + shlex.quote(www)], check=True)
    with tempfile.TemporaryDirectory() as t:
        for n, d in files:
            open(os.path.join(t, n), "wb").write(d)
            tmp = "." + n + ".tmp"
            subprocess.run(["scp", "-q", os.path.join(t, n), host + ":" + www + "/" + tmp], check=True)
            subprocess.run(["ssh", host, "cd %s && chmod 644 %s && mv -f %s %s" % (www, shlex.quote(tmp), shlex.quote(tmp), shlex.quote(n))], check=True)


def definitions(a):
    data = open(DEFS, "rb").read()
    o = json.loads(data)
    version = o.get("version")
    if not isinstance(o.get("schema"), int) or o.get("kind") != "watch-families" or not isinstance(version, int) or version < 1:
        die(DEFS + ": schema, kind or version missing")
    file = "watch-families-%d.json" % version
    sha = hashlib.sha256(data).hexdigest()
    index = (json.dumps({"kind": "watch-definitions", "version": version, "url": file, "sha256": sha}, indent=1) + "\n").encode()
    write([(file, data), ("index.json.sig", sign(index, a.key).encode()), ("index.json", index)],
          DEFS_GITHUB if a.github else a.out, "definitions")
    print("watch-definitions %d %s" % (version, sha[:12]))
    if a.github:
        print("written to %s: commit and push it" % os.path.relpath(DEFS_GITHUB, ROOT))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--definitions", action="store_true")
    ap.add_argument("--github", action="store_true")
    ap.add_argument("--out")
    ap.add_argument("--key")
    a = ap.parse_args()
    a.key = a.key or local_setting("PULSESQUARED_CHANNEL_KEY", "pulsesquared.channelKey")
    if not a.key:
        die("no key: pass --key or set PULSESQUARED_CHANNEL_KEY or pulsesquared.channelKey")
    a.key = os.path.expanduser(a.key)
    if a.github and a.out:
        die("--github and --out exclude each other")
    check_key(a.key)
    if a.definitions:
        return definitions(a)

    entries, zips = [], {}
    for name in sorted(os.listdir(SRC)):
        folder = os.path.join(SRC, name)
        head = next((os.path.join(folder, f) for f in ("pack.yaml", "manifest.yaml") if os.path.isfile(os.path.join(folder, f))), None)
        if head is None:
            continue
        text = open(head).read()
        pid, version = field(text, "id"), field(text, "version")
        spi = field(text, "spi") or field(first_manifest(folder), "spi")
        if not pid or not version or not spi:
            die(name + ": id, version or spi missing")
        data = build_zip(folder)
        file = "%s-%s.zip" % (pid, version)
        zips[file] = data
        entries.append({"id": pid, "name": field(text, "name") or pid, "version": version, "url": file,
                        "sha256": hashlib.sha256(data).hexdigest(), "spi": spi, "changelog": field(text, "description") or ""})
    index = (json.dumps({"name": "Pulse Squared", "plugins": entries}, indent=1) + "\n").encode()
    files = list(zips.items()) + [("index.json.sig", sign(index, a.key).encode()), ("index.json", index)]
    if a.github:
        release(files, "\n".join("- %s %s" % (e["id"], e["version"]) for e in entries))
    else:
        write(files, a.out, "plugins")
    for e in entries:
        print("%s %s %s" % (e["id"], e["version"], e["sha256"][:12]))


if __name__ == "__main__":
    main()
