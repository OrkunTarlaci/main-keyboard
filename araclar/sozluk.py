"""Sıklık listelerinden ve metinlerden sözlük dosyaları üretir: app/src/main/assets/dict/<dil>.bin

Biçim (küçük uçlu):
  'MKD1' | N:i32 | M:i32 | T:i32 | chars:u16[N] | first:i32[N+1] | freq:u8[N] | w1:i32[M] | start:i32[M+1] | next:i32[T]
Düğümler genişlik öncelikli sıradadır: i'nin çocukları first[i]..first[i+1]. freq: 0 kelime değil, 1..127 sıklık, +128 büyük harfle yazılır.
"""
import collections, gzip, io, math, multiprocessing as mp, re, struct, sys, unicodedata, pathlib, bz2, array
V = pathlib.Path(sys.argv[1]); OUT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets/dict"

TR = str.maketrans("Iİ", "ıi")
ES = {"ro": str.maketrans("şţŞŢ", "șțȘȚ"), "ur": str.maketrans("يك", "یک"), "ar": {0x640: None}, "fa": {0x640: None}}
def low(s, l): return unicodedata.normalize("NFC", (s.translate(TR) if l in ("tr", "az") else s).lower().replace("i̇", "i"))

BLOK = {"ar": "؀-ۿ", "fa": "؀-ۿ\u200c", "ur": "؀-ۿ", "he": "א-ת\"'", "hi": "ऀ-ॿ\u200c\u200d", "mr": "ऀ-ॿ\u200c\u200d", "bn": "ঀ-৿\u200c\u200d",
        "gu": "઀-૿\u200c\u200d", "kn": "ಀ-೿\u200c\u200d", "ta": "஀-௿", "te": "ఀ-౿\u200c\u200d", "th": "฀-๿", "ka": "ა-ჰ", "el": "α-ωά-ώΐΰϊϋ",
        "ko": "가-힣", **{k: "а-яѐ-ґ'’" for k in ("be", "bg", "mk", "ru", "uk")}}
def desen(l): return re.compile("[" + BLOK.get(l, "a-zß-öø-ɏạ-ỹ'’·-") + "]+")
def temiz(w, l, d):
    if not d.fullmatch(w) or len(w) > 28: return False
    if w[0] in "'’-·" or w[-1] in "-·'’" or "--" in w: return False
    if l == "tr" and re.search(r"[^a-zçğıöşüâîû']", w): return False
    if l == "tr" and "'" in w: return False
    return not re.search(r"(.)\1\1", w)

def yaz(ad, kelimeler, ikili):
    """kelimeler: [(kelime, 1..127, büyük mü)], ikili: {kelime: [sonraki,...]}"""
    kok = {}
    son = {}
    for w, f, b in kelimeler:
        n = kok
        for c in w: n = n.setdefault(c, {})
        son[w] = f | (128 if b else 0)
    chars, first, freq, yer = array.array("H", [0]), array.array("i"), bytearray([0]), {}
    kuyruk = collections.deque([(kok, "")]); say = 1
    while kuyruk:
        n, p = kuyruk.popleft(); first.append(say)
        for c in sorted(n):
            w = p + c; chars.append(ord(c)); f = son.get(w, 0); freq.append(f)
            if f: yer[w] = say
            say += 1; kuyruk.append((n[c], w))
    first.append(say)
    w1, start, nxt = array.array("i"), array.array("i"), array.array("i")
    for k, w in sorted((yer[w], w) for w in ikili if w in yer):
        w1.append(k); start.append(len(nxt)); nxt.extend(yer[x] for x in ikili[w] if x in yer)
    start.append(len(nxt))
    OUT.mkdir(parents=True, exist_ok=True)
    b = b"MKD1" + struct.pack("<iii", say, len(w1), len(nxt)) + chars.tobytes() + first.tobytes() + bytes(freq) + w1.tobytes() + start.tobytes() + nxt.tobytes()
    (OUT / f"{ad}.bin").write_bytes(b)
    print(ad, "kelime", len(kelimeler), "düğüm", say, "ikili", len(nxt), len(b) // 1024, "KB", flush=True)

def puan(sayilar):
    e, k = math.log(max(sayilar)), math.log(min(sayilar))
    return lambda c: 1 + round(126 * (math.log(c) - k) / max(e - k, .01))

HARF = re.compile(r"[^\W\d_]+(?:['’][^\W\d_]+)?|[.!?,;:\n()\"“”]")
def say_parca(arg):
    metin, l, sozluk = arg
    tek, buyuk, cift = collections.Counter(), collections.Counter(), collections.Counter()
    onceki = None; basta = True
    for m in HARF.finditer(metin):
        t = m[0]
        if not t[0].isalpha(): onceki = None; basta = t in ".!?\n\"“”" or basta; continue
        if l == "tr": t = re.split("['’]", t)[0]
        w = low(t, l).replace("’", "'")
        tek[w] += 1
        if not basta: buyuk[(w, t[0].isupper())] += 1
        if onceki: cift[(onceki, w)] += 1
        onceki = w; basta = False
    return tek, buyuk, collections.Counter({k: v for k, v in cift.items() if v > 1 or l == "tr"}) if len(cift) < 3_000_000 else cift

def parcalar(kaynak, boy=6_000_000):
    b = []; n = 0
    for s in kaynak:
        b.append(s); n += len(s)
        if n > boy: yield "\n".join(b); b = []; n = 0
    if b: yield "\n".join(b)

def altyazi(l, satir):
    try:
        with gzip.open(V / f"sub-{l}.gz", "rt", encoding="utf8", errors="ignore") as f:
            for i, s in enumerate(f):
                if i >= satir: return
                yield s.strip().lstrip("- ")
    except EOFError: return
def viki(yol):
    import pyarrow.parquet as pq
    for g in pq.ParquetFile(yol).iter_batches(2000, columns=["text"]):
        for t in g.column(0): yield t.as_py()
def tatoeba():
    for s in bz2.open(V / "tur.bz2", "rt", encoding="utf8"): yield s.rstrip("\n").split("\t")[-1]

def topla(l, kaynak, havuz):
    T, B, C = collections.Counter(), collections.Counter(), collections.Counter()
    def isle(sonuc):
        nonlocal C
        t, b, c = sonuc.get(); T.update(t); B.update(b); C.update(c)
        # Bellek sınırı: seyrek ikililer ara ara atılır.
        if len(C) > 5_000_000: C = collections.Counter({k: v for k, v in C.items() if v > 2})
    bekleyen = collections.deque()
    for p in parcalar(kaynak):
        bekleyen.append(havuz.apply_async(say_parca, ((p, l, None),)))
        if len(bekleyen) > 6: isle(bekleyen.popleft())
    while bekleyen: isle(bekleyen.popleft())
    C = collections.Counter({k: v for k, v in C.items() if v > 2})
    return T, B, C

def buyukdil(l, adet, havuz):
    d = desen(l)
    konus = topla(l, altyazi(l, 9_000_000), havuz)
    print(l, "altyazı", sum(konus[0].values()), flush=True)
    yazi = (collections.Counter(),) * 3
    if l == "tr":
        yazi = topla(l, viki(V / "trwiki.parquet"), havuz); print("viki", sum(yazi[0].values()), flush=True)
        t = topla(l, tatoeba(), havuz)
        for a, b in zip(konus, t): a.update(b)
    kt, yt = sum(konus[0].values()), max(1, sum(yazi[0].values()))
    # Günlük dil ağır basar, vikipedi özel adları ve güncel kelimeleri getirir.
    puanlar = {}
    for w in set(konus[0]) | set(yazi[0]):
        a, b = konus[0][w], yazi[0][w]
        if a + b < 6 or not temiz(w, l, d) or len(w) == 1 and w not in ("o", "a", "i", "e"): continue
        puanlar[w] = a / kt * .75 + b / yt * .25
    if l == "tr":
        dus = str.maketrans("çğıöşüâîû", "cgiosuaiu"); grup = collections.defaultdict(list); atilan = []
        for w in puanlar: grup[w.translate(dus)].append(w)
        for g in grup.values():
            ust = max(g, key=puanlar.get)
            # "degil", "cok" gibi Türkçe harfsiz yazımlar sözlüğe girmesin
            for w in g:
                if puanlar[w] < puanlar[ust] / 6 and any(p != q and p in "çğıöşü" for p, q in zip(ust, w)): atilan.append(w)
        for w in atilan: del puanlar[w]
    sec = sorted(puanlar, key=puanlar.get, reverse=True)[:adet]
    p = puan([puanlar[w] for w in sec]); icinde = set(sec)
    B = collections.Counter(konus[1]); B.update(yazi[1])
    def buyuk(w): u, k = B[(w, True)], B[(w, False)]; return u >= 3 and u > 2.2 * k
    aday = collections.defaultdict(collections.Counter)
    for (C, tot) in ((konus[2], kt), (yazi[2], yt)):
        for (x, y), c in C.items():
            if c >= 3 and x in icinde and y in icinde: aday[x][y] += c / tot * 1e9
    ikili = {}
    for x, c in aday.items():
        # yalnız çok sık değil, bu kelimeden sonra beklenenden de sık gelenler öne geçer
        s = sum(c.values()); skor = {y: v / s * math.log(2 + (v / s) / (puanlar[y] + 1e-7)) for y, v in c.items()}
        ikili[x] = [y for y, _ in sorted(skor.items(), key=lambda q: -q[1])[:8]]
    yaz(l, [(w, p(puanlar[w]), buyuk(w)) for w in sec], ikili)
    for w in ("nintendo", "merhaba", "nasılsın", "ankara", "günaydın", "how", "good"):
        if w in icinde: print("  ", w, buyuk(w), ikili.get(w))

def kucukdil(l, adet):
    d = desen(l); c = {}
    y = V / "freq" / f"{l if l != 'zh' else 'zh_cn'}.txt"
    if y.exists():
        for s in open(y, encoding="utf8"):
            q = s.split()
            # İzlandaca listenin bir bölümü yanlış karakter kümesiyle (latin-4) çözülmüş; geri çevrilir.
            if l == "is" and len(q) == 2 and re.search("[đūķũ]", q[0]): q[0] = q[0].encode("iso8859-4", "ignore").decode("latin-1")
            # Eski kodlamalardan kalan harfler ve listeye karışmış komşu dil kelimeleri.
            if len(q) == 2 and l in ES: q[0] = q[0].translate(ES[l])
            if l == "uk" and re.search("[ыэёъ]", q[0].lower()): continue
            if len(q) == 2: w = low(q[0], l).replace("’", "'"); c[w] = c.get(w, 0) + int(q[1])
    else:
        for yol in sorted((V / "viki").glob(f"{l}-*.parquet")):
            for t in viki(yol):
                for w in re.findall(r"[^\W\d_]+(?:['’\u200c\u200d][^\W\d_]+)*|[\u0900-\u0dff\u200c\u200d]+", low(t, l)): c[w] = c.get(w, 0) + 1
    c = {w: n for w, n in c.items() if n >= 2 and temiz(w, l, d)}
    sec = sorted(c, key=c.get, reverse=True)[:adet]
    if not sec: print("BOŞ", l); return
    p = puan([c[w] for w in sec]); yaz(l, [(w, p(c[w]), False) for w in sec], {})

if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf8")
    diller = sys.argv[2:]
    with mp.Pool(4) as h:
        for l in diller:
            if l in ("tr", "en"): buyukdil(l, 130_000 if l == "tr" else 70_000, h)
        h.starmap(kucukdil, [(l, 25_000) for l in diller if l not in ("tr", "en")], 1)
