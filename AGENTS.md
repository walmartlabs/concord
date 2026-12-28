# AGENTS

Start here:

- [it/README.md](it/README.md)
- [README.md](README.md)
- [NOTES.md](NOTES.md)

Working approach:

- Read the nearest module `README.md` before editing code in that area.
- Keep `console2/`, backend modules, and runtime/agent changes separated unless the task is explicitly cross-cutting.
- When investigating `it/console` UI test failures, inspect screenshots from `it/console/target/screenshots/` and prefer native vision/image tools when available; use OCR or terminal renderers only as fallback.
- When tests build a `ProcessKey` from `now()`, truncate to microseconds (see the Tests section in [NOTES.md](NOTES.md)); otherwise they pass on macOS but fail on Linux CI.
