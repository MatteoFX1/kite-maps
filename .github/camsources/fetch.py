import sys, subprocess, re, gzip, base64, os, hashlib
os.makedirs("src", exist_ok=True)
for url in open(sys.argv[1]).read().split():
    name = "src/" + hashlib.md5(url.encode()).hexdigest()[:8]
    r = subprocess.run(["curl", "-sSL", "-m", "60", "-A", "Mozilla/5.0 (X11; Linux x86_64; rv:130.0) Gecko/20100101 Firefox/130.0", "-o", name, "-w", "%{http_code} %{content_type} %{size_download} %{url_effective}", url], capture_output=True, text=True)
    print("=====URL", url, "|", r.stdout, r.stderr.strip()[:200])
    if not os.path.exists(name): continue
    data = open(name, "rb").read()
    if data[:4] == b"%PDF":
        subprocess.run(["pdftotext", "-layout", name, name + ".txt"]); data = open(name + ".txt", "rb").read() if os.path.exists(name + ".txt") else b""
    elif data[:2] == b"PK":
        import zipfile
        try: data = re.sub(rb"<[^>]+>", b" ", zipfile.ZipFile(name).read("word/document.xml"))
        except Exception as e: data = str(e).encode()
    text = data.decode("utf8", "replace")
    hits = sorted(set(re.findall(r"""["'(]([^"'() ]*(?:json|kml|csv|geojson|xlsx|arcgis|google\.com/maps|mymaps|umap|api)[^"'() ]*)""", text, re.I)))[:40]
    print("  links:", hits)
    print("  coords-like:", len(re.findall(r"5\d\.\d{4,}", text)), " iframes:", re.findall(r"<iframe[^>]+src=[\"']([^\"']+)", text)[:6])
    if len(data) < 1_500_000 and os.environ.get("DUMP", "") and any(k in url for k in os.environ["DUMP"].split(",")):
        print("=====BEGIN", url); print(base64.b64encode(gzip.compress(data, 9)).decode()); print("=====END", url)
    else:
        print("  head:", re.sub(r"\s+", " ", text[:600]))
