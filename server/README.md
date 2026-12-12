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

Organization members can create Form Files. Each file retains its creator as
owner, and the owner can manage that file's Team access rules. Team access is
scoped to the file and to Teams within the same organization; there is no
organization-wide Form Files Team grant. Making a file public, including via
upload, atomically clears its Team access rules. Public files cannot be
assigned Team access rules; making the file private again does not restore them.

`GET /api/v1/org/{orgName}/formfiles` lists accessible files in path order.
The optional `offset` (default 0), `limit` (default 30) and `filter` (case-insensitive substring match on the file path) query parameters
specify a zero-based row offset and a positive page size. Request one extra
item to determine whether another page exists.

File content uses `/api/v1/org/{orgName}/formfiles/{filePath}`. Management
operations use `/api/v1/org/{orgName}/formfiles-management`: `capacity`, and
`visibility/{filePath}`, `rename/{filePath}`, `access/{filePath}` and
`access-bulk/{filePath}`. Separating these routes allows file paths such as
`capacity` and `images/access` without shadowing file content.

Form Files are intended to be loaded by a browser rendering a custom form:

- every download requires a logged-in user, including `PUBLIC` files;
- uploads are limited to web-asset content types (images, fonts, CSS,
  JavaScript, JSON, HTML, SVG, plain text and WebAssembly); archives and other
  binaries are rejected with a 400;
- files are served with `X-Content-Type-Options: nosniff` and
  `Cross-Origin-Resource-Policy: same-origin`;
- download requests are checked for browser-like headers (`Sec-Fetch-Dest`
  for a page load or subresource, otherwise a same-host `Referer` or
  `Origin`). The check is disabled by default. Set
  `forms.fileAccess.enforceBrowserOnly = true` to reject them with a 403. These headers
  can be forged, so this discourages rather than prevents non-browser use.
- File responses are cacheable by the browser (`Cache-Control: private,
  max-age=<maxAge>` and an `ETag`) so that repeated page loads don't read the
  database. `forms.fileAccess.clientCache.enabled` (default `true`) turns it off, in which case
  responses are sent with `Cache-Control: no-store`.
  `forms.fileAccess.clientCache.maxAge` (default
  `1 hour`) is how long a browser reuses a file without asking the
  server. A user that was allowed to read a file keeps seeing the cached copy for
  that time even if the file is replaced, deleted, made private or the access is
  revoked. After it expires, the browser revalidates with `If-None-Match`; the
  server checks access again and returns `304 Not Modified` without reading the
  file's content, or `200` with the new content.

An organization policy can override the quota with the `formFileStorage` rule:

```json
{
  "formFileStorage": {
    "maxSizeInBytes": 10485760,
    "maxFiles": 200
  }
}
```

`maxSizeInBytes` is the maximum total size of files uploaded to organization
custom-form storage, in bytes, and `maxFiles` is the maximum number of files.
Both are optional; if the policy, rule or an individual value is absent, the
defaults of 5 MiB and 100 files apply. An upload that would exceed either limit
is rejected (replacing an existing file does not add to the file count). An
upload's multipart request may contain at most 64 KiB of overhead beyond the
file itself, including boundaries, headers and other parts. File writes and
quota checks are serialized per organization across server instances without
blocking unrelated foreign-key checks. An optional `msg` provides a violation
message, with `{0}` for the projected usage
and `{1}` for the applicable limit. This quota does not limit custom-form files loaded from Git,
Maven, or directory sources.

The database-backed Form Files concurrency tests use a disposable PostgreSQL
database supplied via `FORM_FILE_TEST_DATABASE_URL`,
`FORM_FILE_TEST_DATABASE_USER`, and `FORM_FILE_TEST_DATABASE_PASSWORD`. The test
user must be able to create and drop a schema.
