from pathlib import Path

p = Path("/etc/nginx/sites-enabled/jobboard")
text = p.read_text()
snippet = Path("/tmp/nginx-taxi-snippet.txt").read_text()
if "location ^~ /taxi/" in text:
    print("taxi location already present")
else:
    needle = "    location / {\n        try_files $uri $uri/ /index.html;\n    }"
    if needle not in text:
        raise SystemExit("needle not found")
    p.write_text(text.replace(needle, snippet + needle, 1))
    print("nginx updated")
