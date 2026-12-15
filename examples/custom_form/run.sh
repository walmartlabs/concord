#!/bin/bash

set -e

SERVER_ADDR="$1"
ORG_NAME="$2"

if [ -z "$SERVER_ADDR" ] || [ -z "$ORG_NAME" ]; then
    echo "Usage: $0 <server-address> <organization-name>" >&2
    exit 1
fi

read -p "Username: " CURL_USER
rm -rf target && mkdir target
cp -R concord.yml forms target/
sed "s|__ORG_NAME__|${ORG_NAME}|g" forms/myForm/index.html > target/forms/myForm/index.html

cd target && zip -r payload.zip concord.yml forms -x 'forms/shared/logo.png' > /dev/null && cd ..

curl -u "$CURL_USER" --fail-with-body --silent --show-error \
    -F archive=@target/payload.zip \
    "http://${SERVER_ADDR}/api/v1/process"
