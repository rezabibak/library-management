
#!/usr/bin/env bash

set -euo pipefail

# Restrict access to newly generated private files.
umask 077

# Resolve the project root independently of the
# directory from which the script is executed.
PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

KEY_DIR="${PROJECT_ROOT}/keys"

PRIVATE_KEY="${KEY_DIR}/private.pem"
PUBLIC_KEY="${KEY_DIR}/public.pem"

mkdir -p "${KEY_DIR}"

chmod 700 "${KEY_DIR}"

# Never silently overwrite existing signing keys.
# Replacing them would invalidate existing JWTs.
if [[ -f "${PRIVATE_KEY}" && -f "${PUBLIC_KEY}" ]]; then

    echo "JWT keys already exist. Skipping generation."

    exit 0

fi

# Refuse to overwrite an incomplete key pair.
if [[ -e "${PRIVATE_KEY}" || -e "${PUBLIC_KEY}" ]]; then

    echo "An incomplete JWT key pair exists." >&2

    echo "Inspect the keys directory before continuing." >&2

    exit 1

fi

# Generate a PKCS#8 RSA private key for JWT signing.
openssl genpkey \
    -algorithm RSA \
    -out "${PRIVATE_KEY}" \
    -pkeyopt rsa_keygen_bits:2048

# Extract the public key for JWT verification.
openssl pkey \
    -in "${PRIVATE_KEY}" \
    -pubout \
    -out "${PUBLIC_KEY}"

chmod 600 "${PRIVATE_KEY}"

chmod 644 "${PUBLIC_KEY}"

echo "JWT key pair generated successfully."
