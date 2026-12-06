# Temporary. Prints a Markdown table with the outcome of every arm of the stall probe.
#
# usage: summary.py <output dir>
import glob
import os
import re
import sys

out = sys.argv[1]
SECOND = "concord-targetplatform-2.25.1.pom"


def parse(path):
    r = {"requested": None, "received": None, "idle": None, "result": "no result", "exit": None, "error": "", "end": None}
    idle_start = None
    with open(path, errors="replace") as f:
        for line in f:
            m = re.match(r"(\d+\.\d+) (.*)", line)
            if not m:
                continue
            t, text = float(m.group(1)), m.group(2)
            r["end"] = t
            if "PROBE idle start" in text:
                idle_start = t
            elif "PROBE idle end" in text and idle_start is not None:
                r["idle"] = t - idle_start
            elif "Downloading from" in text and SECOND in text and r["requested"] is None:
                r["requested"] = t
            elif "Downloaded from" in text and SECOND in text and r["received"] is None:
                r["received"] = t
            elif "BUILD SUCCESS" in text:
                r["result"] = "success"
            elif "BUILD FAILURE" in text:
                r["result"] = "FAILURE"
            elif "PROBE exit code" in text:
                r["exit"] = text.rsplit(" ", 1)[-1]
            elif text.startswith("[ERROR]") and not r["error"] and len(text) > 10:
                r["error"] = text[8:200]
    return r


env = {}
try:
    with open(os.path.join(out, "env.txt")) as f:
        for line in f:
            if ": " in line:
                k, v = line.rstrip("\n").split(": ", 1)
                env[k] = v
except OSError:
    pass

print("### Stall probe: %s / %s / azure=%s aws=%s" % (
    env.get("dmi.sys_vendor", "?"), env.get("dmi.product_name", "?"),
    env.get("azure.location", ""), env.get("aws.region", "")))
print()
print("| Arm | Pause, s | Second request, s | Build | Exit | First error |")
print("|---|---:|---:|---|---|---|")
for path in sorted(glob.glob(os.path.join(out, "arm-*.log"))):
    name = os.path.basename(path)[4:-4]
    r = parse(path)
    if r["requested"] is None:
        took = "not sent"
    elif r["received"] is not None:
        took = "%.1f" % (r["received"] - r["requested"])
    else:
        took = "%.1f, not received" % ((r["end"] or r["requested"]) - r["requested"])
    idle = "%.0f" % r["idle"] if r["idle"] is not None else "?"
    print("| %s | %s | %s | %s | %s | %s |" % (name, idle, took, r["result"], r["exit"], r["error"].replace("|", "/")))
