# Concord Server

- [db](./db) - main database module, included into [impl](./impl)
to autorollout on start;
- [dist](./dist) - the server's distribution. Includes the main
module, the default cfg file and core plugins;
- [impl](./impl) - main app module;
- [plugins](./plugins) - core server-side plugins;
- [queue-client](./queue-client) - WebSocket based client for
the process queue. Used by the Agent;
- [sdk](./sdk) - set of APIs for server plugins.

Server plugins can submit normalized external triggers through the SDK's
`ExternalEventService`. The OneOps plugin requires a server version containing
this service; it remains part of the default server distribution.

## Form file storage

Organizations can store shared assets for custom forms under **Organization >
Form Files**. This storage is intended for custom-form dependencies such as
images and libraries, not general-purpose file hosting. The default organization
quota is 5 MiB (5,242,880 bytes).

An organization policy can override the quota with the `customForm` rule:

```json
{
  "customForm": {
    "maxSizeInBytes": 10485760
  }
}
```

`maxSizeInBytes` is the maximum total size of files uploaded to organization
custom-form storage, in bytes. If the policy or rule is absent, the 5 MiB
default applies. This quota does not limit custom-form files loaded from Git,
Maven, or directory sources.

Organization Form File uploads permit at most 64 KiB of multipart overhead
beyond the file itself. File writes and quota checks are serialized per
organization without blocking unrelated foreign-key checks.

File content uses `/api/v1/org/{orgName}/formfiles/{filePath}`. Capacity and
per-file management operations use `/api/v1/org/{orgName}/formfiles-management`
to avoid collisions with file paths.

The database-backed Form Files concurrency tests use a disposable PostgreSQL
database supplied via `FORM_FILE_TEST_DATABASE_URL`,
`FORM_FILE_TEST_DATABASE_USER`, and `FORM_FILE_TEST_DATABASE_PASSWORD`. The test
user must be able to create and drop a schema.

Making a Form File public, including via upload, atomically clears its Team
access rules. Public files cannot be assigned Team access rules; making the
file private again does not restore them.
