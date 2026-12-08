#!/usr/bin/env bash
# Use the signed official HTTPS archive, not the runner's slow regional HTTP
# mirror. Never disable apt signature or TLS verification.
set -Eeuo pipefail
[[ "$#" -gt 0 ]]
. /etc/os-release
[[ "${ID:-}" == ubuntu && "${VERSION_CODENAME:-}" == noble ]]
[[ "$(dpkg --print-architecture)" == amd64 ]]
keyring=/usr/share/keyrings/ubuntu-archive-keyring.gpg
test -r "$keyring"
missing=()
for pkg in "$@"; do
  case "$pkg" in
    python3-pil|libpulse0|ffmpeg) ;;
    *) printf 'Unexpected host dependency: %s\n' "$pkg" >&2; exit 2 ;;
  esac
  if [[ "$(dpkg-query -W -f='${Status}' "$pkg" 2>/dev/null || true)" != "install ok installed" ]]; then
    missing+=("$pkg")
  fi
done
if (( ${#missing[@]} )); then
  sources=$(mktemp -d)
  trap 'rm -rf "$sources"' EXIT
  chmod 755 "$sources"
  cat > "$sources/ubuntu.list" <<EOF
deb [arch=amd64 signed-by=$keyring] https://archive.ubuntu.com/ubuntu noble main universe restricted multiverse
deb [arch=amd64 signed-by=$keyring] https://archive.ubuntu.com/ubuntu noble-updates main universe restricted multiverse
deb [arch=amd64 signed-by=$keyring] https://security.ubuntu.com/ubuntu noble-security main universe restricted multiverse
EOF
  chmod 644 "$sources/ubuntu.list"
  opts=(-o "Dir::Etc::sourcelist=$sources/ubuntu.list" -o Dir::Etc::sourceparts=-
        -o Acquire::Retries=1 -o Acquire::http::Timeout=12 -o Acquire::https::Timeout=12
        -o APT::Update::Error-Mode=any)
  timeout -k 10s 75s sudo apt-get "${opts[@]}" update
  timeout -k 10s 150s sudo env DEBIAN_FRONTEND=noninteractive apt-get "${opts[@]}" install -y --no-install-recommends "${missing[@]}"
else
  echo 'All required host packages already installed; skipping apt network operations.'
fi
for pkg in "$@"; do
  [[ "$(dpkg-query -W -f='${Status}' "$pkg")" == "install ok installed" ]]
  case "$pkg" in
    python3-pil) /usr/bin/python3 -c 'from PIL import Image; print(Image.__version__)' ;;
    libpulse0) ldconfig -p | grep -F 'libpulse.so.0' ;;
    ffmpeg) ffmpeg -version; ffprobe -version ;;
  esac
done
