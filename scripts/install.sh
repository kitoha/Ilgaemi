#!/usr/bin/env bash
set -eu

fail() {
  echo "$*" >&2
  exit 1
}

detect_platform() {
  [ "$(uname -s)" = "Darwin" ] || fail "지금은 macOS만 설치할 수 있어요. Linux는 README의 소스 빌드를 따라 주세요."
  if [ "$(sysctl -n hw.optional.arm64 2>/dev/null || true)" = "1" ] || [ "$(uname -m)" = "arm64" ]; then
    echo "macos-arm64"
  else
    echo "macos-x64"
  fi
}

checksum_of() {
  if command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1"
  else
    sha256sum "$1"
  fi | awk '{ print $1 }'
}

configured_port() {
  local port=""
  [ -r "$1/config.yml" ] &&
    port="$(sed -n 's/^[[:space:]]\{1,\}port:[[:space:]]*\([0-9]\{1,\}\).*$/\1/p' "$1/config.yml" | head -n 1)"
  echo "${port:-7420}"
}

answers() {
  curl -q --silent --fail --noproxy '*' --max-time 2 "http://127.0.0.1:$1/actuator/health" >/dev/null 2>&1
}

add_to_path() {
  local bin_dir="$1" profile
  case ":$PATH:" in
    *":$bin_dir:"*) return 0 ;;
  esac
  case "${SHELL:-}" in
    */zsh) profile="${ZDOTDIR:-$HOME}/.zshrc" ;;
    */bash) profile="$HOME/.bash_profile" ;;
    *)
      echo "$bin_dir 를 PATH에 더하면 ilgaemi 명령을 바로 쓸 수 있어요."
      return 0
      ;;
  esac
  if ! grep -qF "# added by ilgaemi installer" "$profile" 2>/dev/null; then
    [ -z "$(tail -c 1 "$profile" 2>/dev/null)" ] || echo >> "$profile"
    printf 'export PATH="%s:$PATH" # added by ilgaemi installer\n' "$bin_dir" >> "$profile"
  fi
  echo "$profile 에 PATH를 더했어요. 새 터미널을 열면 ilgaemi 명령을 쓸 수 있어요."
}

main() {
  local base_url="${ILGAEMI_DOWNLOAD_URL:-https://github.com/kitoha/Ilgaemi/releases/latest/download}"
  local home_dir="${ILGAEMI_HOME:-$HOME/.ilgaemi}"
  local bin_dir="${ILGAEMI_BIN_DIR:-$HOME/.local/bin}"
  local app_dir="$home_dir/app"
  local link="$bin_dir/ilgaemi"
  local platform name expected
  platform="${ILGAEMI_PLATFORM:-$(detect_platform)}"
  name="ilgaemi-$platform.tar.gz"

  if [ -e "$link" ] && [ ! -L "$link" ]; then
    fail "$link 에 다른 파일이 있어요. 옮긴 뒤 다시 설치해 주세요."
  fi

  work_dir="$(mktemp -d)"
  trap 'rm -rf "$work_dir"' EXIT
  echo "일개미를 내려받아요 ($platform)..."
  curl -q --fail --silent --show-error --location "$base_url/$name" --output "$work_dir/$name" ||
    fail "내려받지 못했어요: $base_url/$name"
  curl -q --fail --silent --show-error --location "$base_url/$name.sha256" --output "$work_dir/$name.sha256" ||
    fail "내려받지 못했어요: $base_url/$name.sha256"
  expected="$(awk '{ print $1; exit }' "$work_dir/$name.sha256")"
  [ -n "$expected" ] && [ "$(checksum_of "$work_dir/$name")" = "$expected" ] ||
    fail "내려받은 파일이 손상됐어요. 다시 시도해 주세요."
  tar -xzf "$work_dir/$name" -C "$work_dir"
  local unpacked="$work_dir/ilgaemi"
  [ -x "$unpacked/bin/ilgaemi" ] && [ -f "$unpacked/lib/server.jar" ] && [ -x "$unpacked/runtime/bin/java" ] ||
    fail "내려받은 묶음의 구성이 달라요: $name"

  "$unpacked/bin/ilgaemi" uninstall-launchd >/dev/null
  local port waited=0
  port="$(configured_port "$home_dir")"
  while answers "$port"; do
    [ "$waited" -lt 15 ] ||
      fail "$port 포트에서 다른 일개미가 돌고 있어요. 그 서버를 끈 뒤 다시 설치해 주세요."
    sleep 1
    waited=$((waited + 1))
  done

  mkdir -p "$home_dir" "$bin_dir"
  chmod 700 "$home_dir"
  rm -rf "$app_dir.old"
  [ ! -e "$app_dir" ] || mv "$app_dir" "$app_dir.old"
  mv "$unpacked" "$app_dir"
  rm -rf "$app_dir.old"
  ln -sfn "$app_dir/bin/ilgaemi" "$link"
  add_to_path "$bin_dir"

  rm -f "$home_dir/port"
  "$app_dir/bin/ilgaemi" install-launchd --jar "$app_dir/lib/server.jar" --java "$app_dir/runtime/bin/java"
  echo "서버가 켜지기를 기다려요..."
  waited=0
  until [ -r "$home_dir/port" ] && answers "$(tr -d '[:space:]' < "$home_dir/port")"; do
    [ "$waited" -lt "${ILGAEMI_START_TIMEOUT:-60}" ] ||
      fail "서버가 켜지지 않았어요. $home_dir/daemon.log를 확인해 주세요."
    sleep 1
    waited=$((waited + 1))
  done
  "$app_dir/bin/ilgaemi" open
  echo "설치했어요. 지우려면: ilgaemi uninstall"
}

main "$@"
