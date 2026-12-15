#!/usr/bin/env bash
#
# Resolves the "mvn://" dependencies used by the integration tests the same way
# the Concord runtime does (a plain transitive resolution, no targetplatform BOM,
# no exclusions), so that every artifact ends up in ${MAVEN_REPO_LOCAL}. The ITs
# mount that directory as /host/.m2/repository, which avoids hitting Maven Central
# from the test processes.
#
# Failures are not fatal: some ITs reference intentionally broken dependencies.

set -uo pipefail

: "${MAVEN_REPO_LOCAL:?MAVEN_REPO_LOCAL must be set}"

MVN=(./mvnw -s .github/settings.xml -B -ntp -Dmaven.repo.local="${MAVEN_REPO_LOCAL}")

version=$("${MVN[@]}" -q help:evaluate -Dexpression=project.version -DforceStdout)

# mvn://groupId:artifactId[:type]:version -> groupId:artifactId:version[:type]
mapfile -t artifacts < <(
  {
    grep -rhoE 'mvn://[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+(:[A-Za-z0-9_.-]+){1,2}' it \
        --include='*.yml' --include='*.yaml' --include='*.java' --include='*.json' \
      | sed -E 's#^mvn://##; s#\.+$##; s#PROJECT_VERSION#'"${version}"'#' \
      | awk -F: '
          NF == 3 && $3 ~ /^[0-9]/ { print $1 ":" $2 ":" $3 }
          NF == 4 && $4 ~ /^[0-9]/ { print $1 ":" $2 ":" $4 ":" $3 }'

    # referenced from Java code with a computed version
    for a in broken-deps suspend-test dependency-manager-test; do
      echo "com.walmartlabs.concord.it.tasks:${a}:${version}"
    done
  } | sort -u
)

# One throwaway module per artifact, all in a single Maven run. A shared pom would apply version
# mediation between the artifacts (e.g. ansible-tasks 2.15.0 vs 2.16.0), which the runtime doesn't do.
work=$(mktemp -d)
trap 'rm -rf "${work}"' EXIT

modules=""
n=0
for a in "${artifacts[@]}"; do
  IFS=: read -r group artifact ver type <<< "${a}"
  mkdir -p "${work}/m${n}"
  cat > "${work}/m${n}/pom.xml" <<EOF
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>prefetch</groupId>
  <artifactId>m${n}</artifactId>
  <version>1</version>
  <dependencies>
    <dependency>
      <groupId>${group}</groupId>
      <artifactId>${artifact}</artifactId>
      <version>${ver}</version>
      <type>${type:-jar}</type>
    </dependency>
  </dependencies>
</project>
EOF
  modules="${modules}<module>m${n}</module>"
  n=$((n + 1))
done

cat > "${work}/pom.xml" <<EOF
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>prefetch</groupId>
  <artifactId>root</artifactId>
  <version>1</version>
  <packaging>pom</packaging>
  <modules>${modules}</modules>
</project>
EOF

printf 'prefetching:\n'
printf '  %s\n' "${artifacts[@]}"

# --fail-at-end: one unresolvable artifact must not stop the rest
"${MVN[@]}" -f "${work}/pom.xml" --fail-at-end dependency:resolve \
  || echo "::warning::some dependencies could not be prefetched"

# Version ranges (e.g. nimbus-jose-jwt:8.2.1 -> json-smart:[1.3.1,2.3]) need the artifact's maven-metadata.xml.
# Maven stores the metadata it got from Central as maven-metadata-central.xml, which a file:// repository
# (the ITs' /host/.m2/repository) doesn't serve. Publish it under the standard name, otherwise every
# test process asks Central for it.
find "${MAVEN_REPO_LOCAL}" -name 'maven-metadata-central.xml' -not -path '*/com/walmartlabs/concord/*' \
  -exec sh -c 'for f; do cp -n "$f" "$(dirname "$f")/maven-metadata.xml"; done' _ {} +
