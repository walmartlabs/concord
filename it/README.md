# Integration Tests

This directory contains Concord's integration test modules.

Commands:

- Full docker-profile build without tests:
  ```shell
  ./mvnw clean install -Pdocker -DskipTests
  ```
- Single console integration test with Docker-managed dependencies:
  ```shell
  ./mvnw -pl it/console verify -Pit -Pdocker -Dit.test=LoginIT
  ```

The `-Pdocker` IT flow uses the locally built `walmartlabs/concord-server` and
`walmartlabs/concord-agent` images, along with their upstream dependencies. If
you changed those areas, rebuild first with the full docker-profile command
above before running `it/console`.

In the `it/server -Pdocker` flow, Docker starts the outer DB, server, and agent
containers plus a privileged Docker-in-Docker daemon. Maven runs the tests on
the host; only Docker task containers started by Concord flows run inside the
managed daemon. Its Unix socket is shared with the agent, and the daemon and
agent share the temporary directory at the same absolute path. The harness
transfers the locally built `concord-ansible` image to the daemon.

Notes:

- Integration test resources are part of the regression surface. Prefer adding
  new flows or fixtures for additional coverage instead of changing existing
  flows. Modify an existing flow only when the previous behavior is explicitly
  no longer supported, or when the fixture itself is incorrect, and document the
  reason in the corresponding change.
- `it/server` runs its test classes in four JVMs at the same time. All of them
  use the same server and agent, so a test must not depend on the state that
  other tests can change. Add `-Dit.forkCount=1` to run the classes one after
  another.
- The single-test command starts Postgres, Concord Server, Concord Agent,
  and Selenium via Docker.
- The first `LoginIT` run may need to pull browser images, so it can be
  noticeably slower than subsequent runs.
- Failing `it/console` tests write screenshots to
  `it/console/target/screenshots/`.
- New test modules should prefer `testcontainer-concord` instead of the
  older setup pattern used in `it/server`.
- `it/agent-operator` deploys the agent operator into a k3s testcontainer.
  It requires the locally built `walmartlabs/concord-server`,
  `walmartlabs/concord-agent` and `walmartlabs/concord-agent-operator`
  images (see the docker-profile command above). Run it with:
  ```shell
  ./mvnw -pl it/agent-operator verify -Pit -Dit.test=AgentOperatorIT
  ```
- For broader context on prerequisites and the general `-Pit` flow, see
  [../README.md](../README.md).
