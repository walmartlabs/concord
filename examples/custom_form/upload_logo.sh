#!/bin/bash

set -e

SERVER_ADDR="$1"
ORG_NAME="$2"

if [ -z "$SERVER_ADDR" ] || [ -z "$ORG_NAME" ]; then
    echo "Usage: $0 <server-address> <organization-name>" >&2
    exit 1
fi

read -p "Username: " CURL_USER
curl -u "$CURL_USER" --fail-with-body --silent --show-error \
    -X PUT \
    -F "file=@forms/shared/logo.png" \
    "http://${SERVER_ADDR}/api/v1/org/${ORG_NAME}/formfiles/shared/logo.png?visibility=PUBLIC"
