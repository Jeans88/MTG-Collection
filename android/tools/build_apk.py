#!/usr/bin/env python3
"""
Manual offline APK build (Gradle daemon cannot run in this environment because
Java loopback sockets are blocked). Uses aapt2 + javac + d8 + zipalign + apksigner
from the Android SDK in ~/workspace/toolchain, dependencies from the local
Maven repo populated by toolchain/resolve.py.
"""
import glob, os, re, shutil, subprocess, sys, zipfile
import xml.etree.ElementTree as ET

HOME = os.path.expanduser("~")
TC = f"{HOME}/workspace/toolchain"
SDK = f"{TC}/android-sdk"
BT = f"{SDK}/build-tools/34.0.0"
ANDROID_JAR = f"{SDK}/platforms/android-34/android.jar"
JAVA = f"{TC}/jdk/bin/java"
JAVAC = f"{TC}/jdk/bin/javac"
KEYTOOL = f"{TC}/jdk/bin/keytool"
PROJ = f"{HOME}/workspace/magic-apk"
BUILD = f"{PROJ}/build/manual"
REPO = f"{TC}/maven-repo"
APP_ID = "de.jens.magiccollection"
VERSION_CODE = "32"
VERSION_NAME = "1.31"
ANDROID_NS = "http://schemas.android.com/apk/res/android"
ET.register_namespace("android", ANDROID_NS)

def run(cmd, **kw):
    print("+", " ".join(cmd[:6]), "..." if len(cmd) > 6 else "")
    env = dict(os.environ); env["JAVA_HOME"] = f"{TC}/jdk"; env["PATH"] = f"{TC}/jdk/bin:" + env.get("PATH", "")
    r = subprocess.run(cmd, capture_output=True, text=True, env=env, **kw)
    if r.returncode != 0:
        print(r.stdout[-6000:]); print(r.stderr[-6000:], file=sys.stderr)
        raise SystemExit(f"FAILED: {cmd[0]}")
    return r

def vkey(v):
    return [(0, int(p)) if p.isdigit() else (1, p) for p in re.split(r"[.\-]", v)]

def pick_aars():
    best = {}
    for aar in glob.glob(f"{REPO}/**/*.aar", recursive=True):
        rel = os.path.relpath(aar, REPO)
        parts = rel.split(os.sep)
        group, artifact, version = "/".join(parts[:-3]), parts[-3], parts[-2]
        key = (group, artifact)
        if key not in best or vkey(version) > vkey(best[key][0]):
            best[key] = (version, aar)
    return sorted(v[1] for v in best.values())

EXTRA_JARS = [
    "androidx/annotation/annotation-jvm/1.7.1/annotation-jvm-1.7.1.jar",
    # NOTE: collection-1.4.0.jar is an empty multiplatform stub; the real
    # classes (ArrayMap, SimpleArrayMap, ...) live in collection-jvm.
    # Missing these caused NoClassDefFoundError during provider init
    # (instant crash on launch in v1.0).
    "androidx/collection/collection-jvm/1.4.0/collection-jvm-1.4.0.jar",
    "androidx/concurrent/concurrent-futures/1.1.0/concurrent-futures-1.1.0.jar",
    "androidx/arch/core/core-common/2.2.0/core-common-2.2.0.jar",
    "androidx/constraintlayout/constraintlayout-core/1.0.1/constraintlayout-core-1.0.1.jar",
    "androidx/constraintlayout/constraintlayout-solver/2.0.1/constraintlayout-solver-2.0.1.jar",
    "androidx/lifecycle/lifecycle-common/2.6.2/lifecycle-common-2.6.2.jar",
    "androidx/lifecycle/lifecycle-common-java8/2.6.2/lifecycle-common-java8-2.6.2.jar",
    "androidx/resourceinspection/resourceinspection-annotation/1.0.1/resourceinspection-annotation-1.0.1.jar",
    "org/jetbrains/kotlin/kotlin-stdlib/1.9.20/kotlin-stdlib-1.9.20.jar",
    "org/jetbrains/kotlin/kotlin-stdlib-jdk8/1.9.20/kotlin-stdlib-jdk8-1.9.20.jar",
    "org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.6.4/kotlinx-coroutines-core-jvm-1.6.4.jar",
    "org/jetbrains/kotlinx/kotlinx-coroutines-android/1.6.4/kotlinx-coroutines-android-1.6.4.jar",
    "com/google/guava/listenablefuture/1.0/listenablefuture-1.0.jar",
    "com/google/flatbuffers/flatbuffers-java/1.12.0/flatbuffers-java-1.12.0.jar",
    "org/tensorflow/tensorflow-lite-metadata/0.1.0-rc2/tensorflow-lite-metadata-0.1.0-rc2.jar",
    "com/google/firebase/firebase-encoders/16.1.0/firebase-encoders-16.1.0.jar",
    "com/google/firebase/firebase-annotations/16.0.0/firebase-annotations-16.0.0.jar",
    "com/google/code/gson/gson/2.10.1/gson-2.10.1.jar",
    "com/google/errorprone/error_prone_annotations/2.15.0/error_prone_annotations-2.15.0.jar",
    "javax/inject/javax.inject/1/javax.inject-1.jar",
]

def merge_manifest(aars):
    app_manifest = ET.parse(f"{PROJ}/app/src/main/AndroidManifest.xml").getroot()
    app_el = app_manifest.find("application")
    seen = {}
    for child in list(app_el):
        name = child.get(f"{{{ANDROID_NS}}}name", "")
        seen[(child.tag, name)] = child
    extra_top = []
    for aar in aars:
        with zipfile.ZipFile(aar) as z:
            if "AndroidManifest.xml" not in z.namelist():
                continue
            root = ET.fromstring(z.read("AndroidManifest.xml"))
        for child in root:
            if child.tag == "uses-sdk":
                continue
            if child.tag in ("uses-permission", "permission", "queries"):
                # Keep only CAMERA + INTERNET (+ internal AndroidX signature permission)
                pname = child.get(f"{{{ANDROID_NS}}}name", "")
                if child.tag == "uses-permission" and pname not in (
                        "android.permission.CAMERA", "android.permission.INTERNET",
                        "${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"):
                    continue
                extra_top.append(child)
                continue
            if child.tag != "application":
                continue
            for comp in child:
                name = comp.get(f"{{{ANDROID_NS}}}name", "")
                key = (comp.tag, name)
                if key in seen:
                    # merge meta-data children (e.g. InitializationProvider)
                    existing = seen[key]
                    have = {c.get(f"{{{ANDROID_NS}}}name") for c in existing}
                    for sub in comp:
                        if sub.get(f"{{{ANDROID_NS}}}name") not in have:
                            existing.append(sub)
                    continue
                seen[key] = comp
                app_el.append(comp)
    # dedupe top-level extras
    have_top = set()
    existing_perms = {c.get(f"{{{ANDROID_NS}}}name") for c in app_manifest
                      if c.tag == "uses-permission"}
    for el in extra_top:
        if el.tag == "uses-permission" and el.get(f"{{{ANDROID_NS}}}name") in existing_perms:
            continue
        sig = ET.tostring(el).decode()
        sig = sig.replace("${applicationId}", APP_ID)
        if sig in have_top:
            continue
        have_top.add(sig)
        app_manifest.append(el)
    # clean tools: attrs and placeholders, set sdk versions
    for el in app_manifest.iter():
        for attr in list(el.attrib):
            if attr.startswith("{http://schemas.android.com/tools}"):
                del el.attrib[attr]
            elif el.attrib[attr].find("${applicationId}") >= 0:
                el.attrib[attr] = el.attrib[attr].replace("${applicationId}", APP_ID)
    app_manifest.set("package", APP_ID)
    app_manifest.set(f"{{{ANDROID_NS}}}versionCode", VERSION_CODE)
    app_manifest.set(f"{{{ANDROID_NS}}}versionName", VERSION_NAME)
    uses_sdk = ET.Element("uses-sdk")
    uses_sdk.set(f"{{{ANDROID_NS}}}minSdkVersion", "26")
    uses_sdk.set(f"{{{ANDROID_NS}}}targetSdkVersion", "34")
    app_manifest.insert(0, uses_sdk)
    app_el.set(f"{{{ANDROID_NS}}}extractNativeLibs", "true")
    out = f"{BUILD}/AndroidManifest.xml"
    ET.ElementTree(app_manifest).write(out, encoding="utf-8", xml_declaration=True)
    return out


def merge_styleables(res_dirs):
    """Union duplicate <declare-styleable> across libraries (what AGP's merger does)."""
    first = {}
    trees = {}
    for res in res_dirs:
        for vf in sorted(glob.glob(f"{res}/values*/*.xml")):
            try:
                tree = ET.parse(vf)
            except Exception:
                continue
            trees[vf] = tree
            root = tree.getroot()
            for el in list(root):
                if el.tag != "declare-styleable":
                    continue
                name = el.get("name")
                if name not in first:
                    first[name] = (el, {c.get("name") for c in el if c.tag == "attr"})
                else:
                    target, have = first[name]
                    for c in list(el):
                        if c.tag == "attr" and c.get("name") not in have:
                            target.append(c)
                            have.add(c.get("name"))
                    root.remove(el)
    for vf, tree in trees.items():
        tree.write(vf, encoding="utf-8", xml_declaration=True)

def main():
    if os.path.exists(BUILD):
        shutil.rmtree(BUILD)
    os.makedirs(f"{BUILD}/extracted"); os.makedirs(f"{BUILD}/flat")
    os.makedirs(f"{BUILD}/gen"); os.makedirs(f"{BUILD}/classes")
    os.makedirs(f"{BUILD}/dex")
    aars = pick_aars()
    print(len(aars), "AARs")
    packages = []
    class_jars = []
    res_dirs = []
    for aar in aars:
        name = os.path.basename(aar)[:-4]
        dest = f"{BUILD}/extracted/{name}"
        with zipfile.ZipFile(aar) as z:
            z.extractall(dest)
            manifest = z.read("AndroidManifest.xml").decode() if "AndroidManifest.xml" in z.namelist() else ""
        m = re.search(r'package="([^"]+)"', manifest)
        if m:
            packages.append(m.group(1))
        if os.path.exists(f"{dest}/classes.jar"):
            class_jars.append(f"{dest}/classes.jar")
        for extra in glob.glob(f"{dest}/libs/*.jar"):
            class_jars.append(extra)
        if os.path.isdir(f"{dest}/res"):
            res_dirs.append(f"{dest}/res")
    for rel in EXTRA_JARS:
        p = f"{REPO}/{rel}"
        if os.path.exists(p):
            class_jars.append(p)
        else:
            print("missing jar", rel)
    manifest = merge_manifest(aars)

    # --- resources ---
    flats = []
    # app resources first (highest priority in link order)
    merge_styleables(res_dirs)
    all_res = [f"{PROJ}/app/src/main/res"] + res_dirs
    for i, res in enumerate(all_res):
        if not os.listdir(res):
            continue
        out = f"{BUILD}/flat/{i}.zip"
        run([f"{BT}/aapt2", "compile", "--dir", res, "-o", out])
        if os.path.exists(out):
            dest = f"{BUILD}/flat/{i}"
            os.makedirs(dest, exist_ok=True)
            with zipfile.ZipFile(out) as z:
                z.extractall(dest)
            flats += sorted(glob.glob(f"{dest}/**/*.flat", recursive=True))
    unsigned = f"{BUILD}/unsigned.apk"
    extra_pkgs = ":".join(sorted(set(packages)))
    run([f"{BT}/aapt2", "link", "-o", unsigned,
         "-I", ANDROID_JAR,
         "--manifest", manifest,
         "--java", f"{BUILD}/gen",
         "--extra-packages", extra_pkgs,
         "--auto-add-overlay",
         "--min-sdk-version", "26", "--target-sdk-version", "34",
         "--version-code", VERSION_CODE, "--version-name", VERSION_NAME] + flats)

    # --- compile Java ---
    sources = glob.glob(f"{PROJ}/app/src/main/java/**/*.java", recursive=True)
    sources += glob.glob(f"{BUILD}/gen/**/*.java", recursive=True)
    cp = ":".join([ANDROID_JAR] + class_jars)
    run([JAVAC, "-nowarn", "-encoding", "UTF-8", "-source", "8", "-target", "8",
         "-cp", cp, "-d", f"{BUILD}/classes"] + sources)

    # --- dex ---
    app_classes = f"{BUILD}/app-classes.jar"
    with zipfile.ZipFile(app_classes, "w") as z:
        for root, _, files in os.walk(f"{BUILD}/classes"):
            for f in files:
                full = os.path.join(root, f)
                z.write(full, os.path.relpath(full, f"{BUILD}/classes"))
    # d8 chokes on module-info / multi-release entries: strip them
    cleaned = []
    os.makedirs(f"{BUILD}/cleanjars", exist_ok=True)
    for i, jar in enumerate(class_jars):
        out = f"{BUILD}/cleanjars/{i}.jar"
        with zipfile.ZipFile(jar) as zin, zipfile.ZipFile(out, "w") as zout:
            for item in zin.infolist():
                if item.filename == "module-info.class" or item.filename.startswith("META-INF/versions/"):
                    continue
                zout.writestr(item, zin.read(item.filename))
        cleaned.append(out)
    run([f"{SDK}/build-tools/35.0.0/d8", "--lib", ANDROID_JAR, "--min-api", "26",
         "--output", f"{BUILD}/dex", app_classes] + cleaned)

    # --- assemble APK: resources + dex + native libs + assets + services ---
    assembled = f"{BUILD}/assembled.apk"
    services = {}
    with zipfile.ZipFile(unsigned) as zin, zipfile.ZipFile(assembled, "w", zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            zout.writestr(item, zin.read(item.filename))
        for dex in sorted(glob.glob(f"{BUILD}/dex/*.dex")):
            zout.write(dex, os.path.basename(dex))
        # native libs + assets from AARs
        for aar in aars:
            name = os.path.basename(aar)[:-4]
            dest = f"{BUILD}/extracted/{name}"
            for so in glob.glob(f"{dest}/jni/**/*.so", recursive=True):
                arc = "lib/" + os.path.relpath(so, f"{dest}/jni")
                if arc not in zout.namelist():
                    zout.write(so, arc)
            for asset in glob.glob(f"{dest}/assets/**/*", recursive=True):
                if os.path.isfile(asset):
                    arc = "assets/" + os.path.relpath(asset, f"{dest}/assets")
                    if arc not in zout.namelist():
                        zout.write(asset, arc)
        # META-INF/services from jars (merge duplicates)
        for jar in class_jars:
            try:
                with zipfile.ZipFile(jar) as z:
                    for n in z.namelist():
                        if n.startswith("META-INF/services/") and not n.endswith("/"):
                            content = z.read(n).decode(errors="ignore")
                            services.setdefault(n, set()).update(
                                l.strip() for l in content.splitlines() if l.strip())
            except Exception:
                pass
        for n, lines in services.items():
            zout.writestr(n, "\n".join(sorted(lines)) + "\n")

    # --- align + sign (debug key) ---
    aligned = f"{BUILD}/aligned.apk"
    run([f"{BT}/zipalign", "-f", "-p", "4", assembled, aligned])
    keystore = f"{TC}/debug.keystore"
    if not os.path.exists(keystore):
        run([KEYTOOL, "-genkeypair", "-keystore", keystore, "-storepass", "android",
             "-alias", "androiddebugkey", "-keypass", "android",
             "-dname", "CN=Android Debug,O=Android,C=US",
             "-keyalg", "RSA", "-keysize", "2048", "-validity", "10950"])
    signed = f"{BUILD}/MTG-Collection-v{VERSION_NAME.replace('.', '-')}.apk"
    run([f"{BT}/apksigner", "sign", "--ks", keystore, "--ks-pass", "pass:android",
         "--key-pass", "pass:android", "--out", signed, aligned])
    print("APK:", signed, os.path.getsize(signed), "bytes")

if __name__ == "__main__":
    main()
