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

The source form cache is separate from the directory served by `/forms`.
By default it uses a temporary directory; set `forms.cacheDir` for a persistent
cache. The cache and `forms.baseDir` must not overlap. `forms.cacheMaxSize` limits retained
source-form file content to 1 GiB by default; set it to a non-negative number
of bytes. On admission, older entries are evicted first. An export that exceeds
the limit, or cannot fit because entries are in use, is served from temporary
files and not retained. If the limit is reduced, existing entries are trimmed
on subsequent admissions when they are not in use; the cache can temporarily
exceed the new limit. Temporary export workspaces, directory metadata and lock
files are not included in the limit and can require additional disk space.
Work left by an interrupted export is removed when its lock stripe is next used.
The directory is dedicated to Concord's cache; cache admissions scan the
retained entries to calculate usage.

Servers sharing a cache directory must use the same limit and a filesystem that
supports cross-process file locks and atomic directory moves. All servers using
the directory must use this cache implementation; do not remove its lock files
while servers are running.
