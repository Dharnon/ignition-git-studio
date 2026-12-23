#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(git -C "$SCRIPT_DIR/.." rev-parse --show-toplevel 2>/dev/null || (cd "$SCRIPT_DIR/.." && pwd))"

OUT_DIR="${OUT_DIR:-$HOME/.config/ignition-git-studio/signing}"
ALIAS="rungsmith-signing"
DN="CN=RungSmith Ignition Git Studio, OU=Engineering, O=RungSmith, C=ES"
VALIDITY_DAYS=1825

usage() {
    cat <<EOF
Usage: $(basename "$0") [--out-dir <dir>]

Generates a 3072-bit RSA self-signed code-signing certificate for Ignition Git Studio:
  - rungsmith-signing.p12  (PKCS12 keystore)
  - rungsmith-signing.pem  (PEM certificate)
  - rungsmith-signing.p7b  (DER PKCS#7 certificate chain)
  - signing.env            (shell environment exports for Gradle signing)

Defaults to: \$HOME/.config/ignition-git-studio/signing
Set SIGNING_PASSWORD to reuse a specific password; otherwise a random password is generated.
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --out-dir)
            if [[ $# -lt 2 || -z "${2:-}" ]]; then
                echo "Error: --out-dir requires a directory argument" >&2
                exit 1
            fi
            OUT_DIR="$2"
            shift 2
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo "Error: unknown argument: $1" >&2
            usage >&2
            exit 1
            ;;
    esac
done

resolve_path() {
    local target="$1"
    if command -v realpath >/dev/null 2>&1; then
        realpath -m -- "$target"
    else
        python3 -c 'import os, sys; print(os.path.realpath(sys.argv[1]))' "$target"
    fi
}

REPO_ROOT_RESOLVED="$(resolve_path "$REPO_ROOT")"
OUT_DIR_RESOLVED="$(resolve_path "$OUT_DIR")"

if [[ "$OUT_DIR_RESOLVED" == "$REPO_ROOT_RESOLVED" || "$OUT_DIR_RESOLVED" == "$REPO_ROOT_RESOLVED"/* ]]; then
    echo "Error: refusing to write signing keys inside the Git repository ($REPO_ROOT_RESOLVED)" >&2
    exit 1
fi

for cmd in keytool openssl; do
    if ! command -v "$cmd" >/dev/null 2>&1; then
        echo "Error: required tool not found in PATH: $cmd" >&2
        exit 1
    fi
done

mkdir -p "$OUT_DIR_RESOLVED"
chmod 700 "$OUT_DIR_RESOLVED"

P12_FILE="$OUT_DIR_RESOLVED/rungsmith-signing.p12"
PEM_FILE="$OUT_DIR_RESOLVED/rungsmith-signing.pem"
P7B_FILE="$OUT_DIR_RESOLVED/rungsmith-signing.p7b"
ENV_FILE="$OUT_DIR_RESOLVED/signing.env"

for f in "$P12_FILE" "$PEM_FILE" "$P7B_FILE" "$ENV_FILE"; do
    if [[ -e "$f" ]]; then
        echo "Error: output file already exists: $f" >&2
        exit 1
    fi
done

if [[ -n "${SIGNING_PASSWORD:-}" ]]; then
    SIGN_PW="$SIGNING_PASSWORD"
else
    SIGN_PW="$(openssl rand -base64 24 | tr -d '\r\n')"
fi

export RS_SIGNING_PW="$SIGN_PW"
trap 'unset RS_SIGNING_PW SIGN_PW' EXIT

keytool -genkeypair \
    -alias "$ALIAS" \
    -keyalg RSA \
    -keysize 3072 \
    -validity "$VALIDITY_DAYS" \
    -storetype PKCS12 \
    -keystore "$P12_FILE" \
    -storepass:env RS_SIGNING_PW \
    -keypass:env RS_SIGNING_PW \
    -dname "$DN" \
    -ext KeyUsage=digitalSignature \
    -ext ExtendedKeyUsage=codeSigning

keytool -exportcert \
    -rfc \
    -alias "$ALIAS" \
    -keystore "$P12_FILE" \
    -storepass:env RS_SIGNING_PW \
    -file "$PEM_FILE"

openssl crl2pkcs7 -nocrl \
    -certfile "$PEM_FILE" \
    -outform DER \
    -out "$P7B_FILE"

umask 077
{
    printf 'export IGNITION_SIGNING_KEYSTORE_FILE=%q\n' "$P12_FILE"
    printf 'export IGNITION_SIGNING_KEYSTORE_PASSWORD=%q\n' "$SIGN_PW"
    printf 'export IGNITION_SIGNING_CERT_FILE=%q\n' "$P7B_FILE"
    printf 'export IGNITION_SIGNING_CERT_ALIAS=%q\n' "$ALIAS"
    printf 'export IGNITION_SIGNING_CERT_PASSWORD=%q\n' "$SIGN_PW"
} > "$ENV_FILE"

chmod 600 "$P12_FILE" "$PEM_FILE" "$P7B_FILE" "$ENV_FILE"

echo "Generated signing credentials in: $OUT_DIR_RESOLVED"
echo "  Keystore:    $P12_FILE"
echo "  Certificate: $PEM_FILE"
echo "  Chain (P7B): $P7B_FILE"
echo "  Env file:    $ENV_FILE"
