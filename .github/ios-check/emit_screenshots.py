import base64
import sys

CHUNK = 3900
for label in sys.argv[1:]:
    path = "out/small/%s.jpg" % label
    try:
        data = base64.b64encode(open(path, "rb").read()).decode()
    except OSError:
        print("::notice title=Screenshot %s::%s was not captured" % (label, label))
        continue
    parts = [data[i:i + CHUNK] for i in range(0, len(data), CHUNK)]
    for index, part in enumerate(parts, 1):
        print("::notice title=Screenshot %s (%d/%d)::%s part %d/%d%%0A%s" % (label, index, len(parts), label, index, len(parts), part))
