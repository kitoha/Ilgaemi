#!/usr/bin/env bash
set -eu

usage() {
  cat <<'USAGE'
사용법: scripts/package.sh [--platform macos-arm64|macos-x64] [--jdk 대상_JDK_홈] [--jar server.jar] [--out 폴더]

  JRE를 넣은 설치 묶음 ilgaemi-<platform>.tar.gz와 .sha256을 만들어요.
  --jdk   묶음에 넣을 JDK. 다른 CPU용을 만들면 jmods 폴더가 있는 그 CPU의 JDK 홈을 주세요 (jlink와 같은 버전)
  --jar   이미 빌드한 서버 jar (기본: ./gradlew :server:bootJar)
USAGE
}

fail() {
  echo "$*" >&2
  exit 1
}

root="$(cd "$(dirname "$0")/.." && pwd -P)"
host_platform="macos-$([ "$(uname -m)" = "arm64" ] && echo arm64 || echo x64)"
platform="$host_platform"
target_jdk=""
jar=""
out="$root/build/dist"

while [ $# -gt 0 ]; do
  case "$1" in
    --platform) platform="$2"; shift 2 ;;
    --jdk) target_jdk="$2"; shift 2 ;;
    --jar) jar="$2"; shift 2 ;;
    --out) out="$2"; shift 2 ;;
    -h | --help) usage; exit 0 ;;
    *) usage >&2; exit 1 ;;
  esac
done

case "$platform" in
  macos-arm64) expected_arch="aarch64" ;;
  macos-x64) expected_arch="x86_64" ;;
  *) fail "알 수 없는 platform이에요: $platform" ;;
esac

[ -n "${JAVA_HOME:-}" ] || JAVA_HOME="$(/usr/libexec/java_home -v 25)" || fail "Java 25를 찾을 수 없어요. JAVA_HOME을 알려 주세요."
jlink="$JAVA_HOME/bin/jlink"
[ -x "$jlink" ] || fail "jlink를 찾을 수 없어요: $jlink"
if [ -z "$target_jdk" ]; then
  [ "$platform" = "$host_platform" ] || fail "$platform 묶음에는 --jdk로 그 CPU의 JDK 홈을 알려 주세요."
  target_jdk="$JAVA_HOME"
fi
grep -q "^OS_ARCH=\"$expected_arch\"" "$target_jdk/release" || fail "$target_jdk 는 $platform 용 JDK가 아니에요."
module_path=()
if [ -d "$target_jdk/jmods" ]; then
  module_path=(--module-path "$target_jdk/jmods")
elif [ "$target_jdk" != "$JAVA_HOME" ]; then
  fail "다른 CPU용 묶음에는 jmods 폴더가 있는 JDK가 필요해요: $target_jdk/jmods"
fi

if [ -z "$jar" ]; then
  (cd "$root" && ./gradlew :server:bootJar --quiet)
  jar="$root/server/build/libs/server.jar"
fi
[ -f "$jar" ] || fail "서버 jar를 찾을 수 없어요: $jar"

work_dir="$(mktemp -d)"
trap 'rm -rf "$work_dir"' EXIT
bundle="$work_dir/ilgaemi"
mkdir -p "$bundle/bin" "$bundle/lib" "$out"
cp "$root/cli/ilgaemi" "$bundle/bin/ilgaemi"
chmod 755 "$bundle/bin/ilgaemi"
cp "$jar" "$bundle/lib/server.jar"
cp "$root/LICENSE" "$bundle/LICENSE"
"$jlink" \
  ${module_path[@]+"${module_path[@]}"} \
  --add-modules java.se,jdk.unsupported,jdk.management,jdk.zipfs,jdk.localedata,jdk.charsets \
  --include-locales=en,ko \
  --strip-debug --no-header-files --no-man-pages --compress zip-6 \
  --output "$bundle/runtime"

name="ilgaemi-$platform.tar.gz"
tar -czf "$out/$name" -C "$work_dir" ilgaemi
(cd "$out" && shasum -a 256 "$name" > "$name.sha256")
cp "$root/scripts/install.sh" "$out/install.sh"
echo "만들었어요: $out/$name"
