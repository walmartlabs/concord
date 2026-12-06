# Temporary. Prefixes every line of stdin with the current time (epoch seconds).
import sys
import time

for line in sys.stdin:
    sys.stdout.write("%.3f %s" % (time.time(), line))
    sys.stdout.flush()
