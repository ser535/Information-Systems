#!/usr/bin/env bash
# Run after Gradle bootJar with -PangularDist.
set -euo pipefail
cd "$(dirname "$0")"
arch=${1:?Specify arm64 or amd64}
case $arch in arm64|amd64) ;; *) exit 2;; esac
out=${OUT_DIR:-"$PWD/dist"}
dest="$out/LexFlow-$arch"
mkdir -p "$dest"
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
cp -R image "$temp/"
: "${LICENSE_PUBLIC_KEY:?Export the issuer public key before building}"
# Only the issuer public key is part of the application image.
printf '%s' "$LICENSE_PUBLIC_KEY" | openssl base64 -d -A |
  openssl rsa -pubin -inform DER -pubout -outform DER |
  openssl base64 -A > "$temp/image/issuer.pub"
[[ -s "$temp/image/issuer.pub" && "$(cat "$temp/image/issuer.pub")" == "$LICENSE_PUBLIC_KEY" ]] ||
  { echo "Invalid issuer public key" >&2; exit 1; }
mkdir "$temp/db"
while read -r src name; do
  cp "../$src" "$temp/db/$name"
done < <(sed -n 's,.*\./\(db/[^:]*\):/docker-entrypoint-initdb.d/\([^:]*\):.*,\1 \2,p' ../compose.yaml)
test -s "$temp/db/11-workspace.sql"
test -s "$temp/db/10-seed.sql"
for component in db app; do
  if [[ $component == app ]]; then
    cp "${JAR:-../build/libs/lawfirm-backend-0.1.0.jar}" "$temp/app.jar"
    unzip -p "$temp/app.jar" BOOT-INF/classes/static/index.html >/dev/null
  fi
  docker buildx build --platform "linux/$arch" --provenance=false -t "lexflow/$component:3.1-$arch" \
    -f "$temp/image/Dockerfile.$component" --output "type=docker,dest=$temp/$component.tar" "$temp"
  gzip -1c "$temp/$component.tar" > "$dest/$component.tar.gz"
done
cp client/* "$dest/"
echo "$arch" > "$dest/architecture"
chmod +x "$dest/lexflow"
(cd "$dest"; if command -v sha256sum >/dev/null; then sha256sum app.tar.gz db.tar.gz; else shasum -a 256 app.tar.gz db.tar.gz; fi > SHA256SUMS)
COPYFILE_DISABLE=1 tar -cf "$out/LexFlow-$arch.tar" -C "$out" \
  "LexFlow-$arch/"{app.tar.gz,db.tar.gz,architecture,lexflow,compose.yaml,README.md,SHA256SUMS}
