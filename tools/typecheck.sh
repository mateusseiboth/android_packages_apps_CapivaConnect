#!/bin/bash
# Compiles the app on the host with the tree's Kotlin compiler and Compose plugin, against the
# prebuilt androidx jars and the framework, coroutines, org.json and zxing jars of a previous build
# (out/soong/.intermediates). A quick check before a full build; it builds no APK.
#   tools/typecheck.sh [WORK_DIR]
set -e
HERE=$(cd "$(dirname "$0")/.." && pwd)
TOP=${ANDROID_BUILD_TOP:-$(cd "$HERE/../../.." && pwd)}
WORK=${1:-$HERE/build/typecheck}
M=$TOP/prebuilts/sdk/current/androidx/m2repository/androidx
INTER=$TOP/out/soong/.intermediates
rm -rf "$WORK" && mkdir -p "$WORK/libs" "$WORK/gen"

for a in $(cd "$M" && ls -d compose/*/* lifecycle/* activity/* savedstate/* navigationevent/* core/core \
           collection/collection-jvm annotation/annotation-jvm annotation/annotation-experimental); do
  v=$(ls "$M/$a" | sort -V | tail -1)
  for f in "$M/$a/$v"/*; do
    case "$f" in
      *sources*) ;;
      *.aar) unzip -p "$f" classes.jar > "$WORK/libs/$(echo "$a" | tr / _).jar" 2>/dev/null || true ;;
      *.jar) cp "$f" "$WORK/libs/" ;;
    esac
  done
done

# R with every resource name the code may use.
python3 - "$HERE/res" "$WORK/gen/R.kt" <<'PY'
import os, sys, xml.etree.ElementTree as ET
res, out = sys.argv[1], sys.argv[2]
kinds = {}
for name in ("values/strings.xml",):
    for e in ET.parse(os.path.join(res, name)).getroot():
        kind = {"string": "string", "plurals": "plurals"}.get(e.tag)
        if kind: kinds.setdefault(kind, []).append(e.get("name"))
for d in os.listdir(res):
    kind = d.split("-")[0]
    if kind in ("drawable", "mipmap", "xml"):
        kinds.setdefault(kind, []).extend(f.rsplit(".", 1)[0] for f in os.listdir(os.path.join(res, d)))
n = 0
body = []
for kind, names in kinds.items():
    lines = []
    for name in sorted(set(names)):
        n += 1
        lines.append(f"        const val {name} = {n}")
    body.append(f"    object {kind} {{\n" + "\n".join(lines) + "\n    }")
open(out, "w").write("package org.lineageos.capivaconnect\n\nobject R {\n" + "\n".join(body) + "\n}\n")
PY

CP=$(ls "$WORK"/libs/*.jar | tr '\n' ':')
CP=$CP$INTER/external/kotlinx.coroutines/kotlinx_coroutines/linux_glibc_common/combined/kotlinx_coroutines.jar
CP=$CP:$INTER/frameworks/base/framework-minus-apex/android_common/combined/framework.jar
CP=$CP:$(ls "$INTER"/libcore/core-libart/android_common*/combined/core-libart.jar | head -1)
CP=$CP:$INTER/external/zxing/zxing-core/android_common/javac/zxing-core.jar
# ConnectivityManager, NsdManager, WifiManager and MediaStore live in their mainline modules.
CP=$CP:$INTER/packages/modules/Connectivity/framework/framework-connectivity.impl/android_common/combined/framework-connectivity.jar
CP=$CP:$INTER/packages/modules/Connectivity/framework-t/framework-connectivity-t.impl/android_common/turbine-combined/framework-connectivity-t.jar
CP=$CP:$INTER/packages/modules/Wifi/framework/framework-wifi.impl/android_common/turbine-combined/framework-wifi.jar
CP=$CP:$INTER/packages/providers/MediaProvider/apex/framework/framework-mediaprovider.impl/android_common/turbine-combined/framework-mediaprovider.jar
JAVA_OPTS="-Xmx1536m" nice -n 19 "$TOP/external/kotlinc/bin/kotlinc" -no-reflect -jvm-target 21 \
  -Xplugin="$TOP/external/kotlinc/lib/compose-compiler-plugin.jar" \
  -cp "$CP" -d "$WORK/out" "$HERE/src" "$WORK/gen"
echo "typecheck: ok"
