"""Emoji, emoji birleştirme, Çince, Japonca ve klavye düzeni dosyalarını üretir (app/src/main/assets)."""
import array, collections, json, math, pathlib, re, struct, sys, unicodedata
V = pathlib.Path(sys.argv[1]); A = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets"; A.mkdir(parents=True, exist_ok=True)
sys.stdout.reconfigure(encoding="utf8")

# ---------------------------------------------------------------- Emoji
GRUP = {"Smileys & Emotion": "Smiley'ler ve İfadeler", "People & Body": "İnsanlar", "Animals & Nature": "Hayvanlar ve Doğa", "Food & Drink": "Yiyecek ve İçecek",
        "Travel & Places": "Seyahat ve Yerler", "Activities": "Etkinlikler", "Objects": "Nesneler", "Symbols": "Semboller", "Flags": "Bayraklar"}
YENI = {"cracking face": "çatlayan yüz", "leftwards thumb sign": "sola bakan başparmak", "rightwards thumb sign": "sağa bakan başparmak", "monarch butterfly": "kral kelebeği",
        "pickle": "turşu", "lighthouse": "deniz feneri", "meteor": "göktaşı meteor", "eraser": "silgi", "net with handle": "saplı file kepçe"}
def anno(l):
    d = {}
    for k in ("annotations", "annotationsDerived"):
        j = json.load(open(V / f"ann/{l}-{k}.json", encoding="utf8"))[k]["annotations"]
        for e, x in j.items(): d[e.replace("\ufe0f", "")] = (x.get("tts", [""])[0], x.get("default", []))
    return d
def emoji():
    tr, en = anno("tr"), anno("en"); out = []; ana = {}; g = None
    for s in open(V / "emoji-test.txt", encoding="utf8"):
        if s.startswith("# group:"): g = GRUP.get(s[9:].strip()); 
        if s.startswith("# group:") and g: out.append(["#", g])
        m = re.match(r"([0-9A-F ]+?)\s*; fully-qualified\s*# (\S+) E([\d.]+) (.*)", s)
        if not m or not g: continue
        e, v, ad = m[2], m[3], m[4]; b = e.replace("\ufe0f", "")
        kok = re.sub("[\U0001f3fb-\U0001f3ff]", "", b)
        if kok != b and kok in ana: ana[kok][3].append(e); continue
        t = tr.get(b, (YENI.get(ad, ad), [])); n = en.get(b, (ad, []))
        kel = " ".join(dict.fromkeys(" ".join([*t[1], n[0], *n[1]]).lower().split()))
        r = [e, v, t[0] or ad, [], kel]; ana[b] = r; out.append(r)
    # El ele tutuşan çiftler: ten rengi tek renkli tabanda da görünür
    with open(A / "emoji.txt", "w", encoding="utf8", newline="\n") as f:
        for r in out: f.write("#" + r[1] + "\n" if r[0] == "#" else "\t".join([r[0], r[1], r[2], " ".join(r[3]), r[4]]) + "\n")
    print("emoji", sum(1 + len(r[3]) for r in out if r[0] != "#"), "taban", len(ana))

def mutfak():
    d = json.load(open(V / "kitchen.json", encoding="utf8"))["data"]; cift = {}
    for e in d.values():
        for l in e["combinations"].values():
            for c in l:
                if not c["isLatest"]: continue
                L, R, t = c["leftEmojiCodepoint"], c["rightEmojiCodepoint"], c["date"]
                u = lambda x: "-".join("u" + p for p in x.split("-"))
                if c["gStaticUrl"] != f"https://www.gstatic.com/android/keyboard/emojikitchen/{t}/{u(L)}/{u(L)}_{u(R)}.png": cift.setdefault("bozuk", []).append(c["gStaticUrl"]); continue
                cift[(L, R)] = t
    bozuk = cift.pop("bozuk", []); ad = sorted({x for k in cift for x in k}, key=lambda x: d.get(x, {}).get("gBoardOrder", 9999)); gun = sorted(set(cift.values()))
    ix = {x: i for i, x in enumerate(ad)}; gx = {x: i for i, x in enumerate(gun)}
    v = sorted((ix[a] << 10 | ix[b]) | gx[t] << 20 for (a, b), t in cift.items()); v.sort(key=lambda q: q & 0xFFFFF)
    (A / "mutfak.txt").write_text(" ".join(ad) + "\n" + " ".join(gun) + "\n", encoding="utf8", newline="\n")
    (A / "mutfak.bin").write_bytes(array.array("I", v).tobytes()); print("birleşim", len(v), "emoji", len(ad), "gün", len(gun), "uymayan adres", len(bozuk), bozuk[:2])

# ---------------------------------------------------------------- Çevirmeli yazım (Çince, Japonca)
def cevirmeli(ad, giris):
    """giris: {okunuş: {yazılış: maliyet}}; düşük maliyet önce."""
    k = sorted(giris, key=lambda s: s.encode("utf-16-be")); kb, wb = [], []; ko, cs, wo, mal = array.array("i", [0]), array.array("i", [0]), array.array("i", [0]), array.array("H"); a = b = 0
    for x in k:
        kb.append(x); a += len(x.encode("utf-16-le")) // 2; ko.append(a)
        for w, c in sorted(giris[x].items(), key=lambda q: q[1]): wb.append(w); b += len(w.encode("utf-16-le")) // 2; wo.append(b); mal.append(min(65535, int(c)))
        cs.append(len(mal))
    bas = lambda x: "".join(p[0] for p in x.split("'"))
    sira = array.array("i", sorted(range(len(k)), key=lambda i: (bas(k[i]), i)) if ad == "zh" else [])
    (A / "dict" / f"{ad}.bin").write_bytes(b"MKC1" + struct.pack("<iiiii", len(k), len(mal), a, b, len(sira)) + ko.tobytes() + cs.tobytes() + wo.tobytes() + sira.tobytes() + mal.tobytes() + "".join(kb).encode("utf-16-le") + "".join(wb).encode("utf-16-le"))
    print(ad, "okunuş", len(k), "kelime", len(mal), (A / "dict" / f"{ad}.bin").stat().st_size // 1024, "KB")
def yalin(p):
    p = p.replace("ü", "v").replace("ǖ", "v").replace("ǘ", "v").replace("ǚ", "v").replace("ǜ", "v").replace("ń", "n").replace("ň", "n").replace("ǹ", "n").replace("ḿ", "m")
    return "".join(c for c in unicodedata.normalize("NFD", p) if not unicodedata.combining(c)).replace("ê", "e")
def cince():
    tek = {}
    for s in open(V / "pinyin.txt", encoding="utf8"):
        m = re.match(r"U\+([0-9A-F]+): (\S+)", s)
        if m: tek[chr(int(m[1], 16))] = list(dict.fromkeys(yalin(x) for x in m[2].split(",")))
    obek = {}
    for s in open(V / "phrase.txt", encoding="utf8"):
        if ": " in s and not s.startswith("#"): w, p = s.strip().split(": ", 1); obek[w] = [yalin(x) for x in p.split()]
    g = collections.defaultdict(dict); top = 0; kel = []
    for s in open(V / "jieba.txt", encoding="utf8"):
        w, f, *_ = s.split(); f = int(f)
        if f >= 3 and len(w) <= 7 and all(c in tek for c in w): kel.append((w, f)); top += f
    # Günlük konuşma sıklığı (altyazılar) ağır basar: 你好 gibi kelimeler öne gelir.
    alt = {}
    for s in open(V / "freq/zh_cn.txt", encoding="utf8"):
        q = s.split()
        if len(q) == 2 and all(c in tek for c in q[0]) and len(q[0]) <= 7: alt[q[0]] = int(q[1])
    at = sum(alt.values()); var = dict(kel)
    kel += [(w, 0) for w, n in alt.items() if n > 20 and w not in var]
    for w, f in kel:
        c = -math.log(.35 * f / top + .65 * alt.get(w, 0) / at) * 500
        if len(w) == 1:
            for i, p in enumerate(tek[w]): g[p][w] = c + i * 1400
        else:
            p = obek.get(w) or [tek[x][0] for x in w]
            if len(p) == len(w): g["'".join(p)][w] = c
    for w, ps in tek.items():
        if "\u4e00" <= w <= "\u9fff":
            for i, p in enumerate(ps): g[p].setdefault(w, 11000 + i * 500)
    cevirmeli("zh", {k: v for k, v in g.items() if re.fullmatch(r"[a-z']+", k)})
def japonca():
    hep = []
    for i in range(10):
        for s in open(V / f"mozc/{i}.txt", encoding="utf8"):
            q = s.rstrip("\n").split("\t")
            if len(q) >= 5 and len(q[0]) <= 12 and re.fullmatch("[ぁ-ゖー]+", q[0]): hep.append((int(q[3]), q[0], q[4]))
    hep.sort(); g = collections.defaultdict(dict); n = 0
    for c, k, w in hep:
        if w in g[k]: continue
        kata = "".join(chr(ord(x) + 0x60) if "ぁ" <= x <= "ゖ" else x for x in k)
        g[k][w] = c + (2500 if w == kata and len(k) <= 3 else 0); n += 1
        if n >= 200_000: break
    cevirmeli("ja", {k: v for k, v in g.items() if v})

# ---------------------------------------------------------------- Düzenler
Q, QZ = "q w e r t y u i o p / a s d f g h j k l / z x c v b n m", "q w e r t z u i o p / a s d f g h j k l / y x c v b n m"
def inscript(taban, ek=""):
    # Hint yazıları aynı sırayı paylaşır; harfler blok kaydırılarak bulunur.
    sat = ["ौ|औ ै|ऐ ा|आ ी|ई ू|ऊ ब|भ ह|ङ ग|घ द|ध ज|झ ड|ढ", "ो|ओ े|ए ्|अ ि|इ ु|उ प|फ र|ृ क|ख त|थ च|छ ट|ठ", "ं|ँ म|ण न|ञ व|ऋ ल|ळ स|श य|ष ः|़"]
    if taban == 0xB80: sat = ["ौ|औ ै|ऐ ा|आ ी|ई ू|ऊ ह|ङ ज|ञ ऱ ट", "ो|ओ े|ए ्|अ ि|इ ु|उ प र क|ः त च", "ॊ|ऒ ॆ|ऎ म|ण न|ऩ व|ऴ ल|ळ स|श य|ष"]
    kay = lambda c: c if c in "|" else (lambda x: x if unicodedata.category(x) != "Cn" else "")(chr(ord(c) - 0x900 + taban))
    r = []
    for s in sat:
        t = []
        for k in s.split():
            q = [x for x in ("".join(kay(c) for c in p) for p in k.split("|")) if x]
            if q: t.append("|".join(q))
        r.append(" ".join(t))
    return " / ".join(r)
def kaydir(s, taban): return "".join(chr(ord(c) - 0x900 + taban) if "\u0900" <= c < "\u0980" else c for c in s)
HINT = "े:ॆ,ऎ ो:ॊ,ऒ न:ङ,ऩ र:ऱ,ॠ ु:ॅ ा:ॉ,ऑ व:ऴ"
DUZEN = {
 "tr": ("Türkçe", "Türkçe", "q w e r t y u ı|I o p ğ ü / a s d f g h j k l ş i|İ / z x c v b n m ö ç", "a:â i:î u:û ı:i o:ô s:ß e:é n:ñ"),
 "en": ("English", "İngilizce", Q, ""), "de": ("Deutsch", "Almanca", "q w e r t z u i o p ü / a s d f g h j k l ö ä / y x c v b n m", "s:ß"),
 "fr": ("Français", "Fransızca", "a z e r t y u i o p / q s d f g h j k l m / w x c v b n '", "e:é,è,ê,ë a:à,â,æ c:ç u:ù,û,ü o:ô,œ i:î,ï"),
 "es": ("Español", "İspanyolca", "q w e r t y u i o p / a s d f g h j k l ñ / z x c v b n m", "a:á e:é i:í o:ó u:ú,ü"),
 "it": ("Italiano", "İtalyanca", Q, "a:à e:è,é i:ì o:ò u:ù"), "pt": ("Português", "Portekizce", Q, "a:ã,á,â,à e:é,ê i:í o:õ,ó,ô u:ú c:ç"),
 "nl": ("Nederlands", "Felemenkçe", Q, "e:ë,é i:ï o:ö,ó u:ü a:ä,á"), "af": ("Afrikaans", "Afrikaans", Q, "e:ê,ë,é i:î,ï o:ô,ö u:û,ü a:á"),
 "sv": ("Svenska", "İsveççe", "q w e r t y u i o p å / a s d f g h j k l ö ä / z x c v b n m", "e:é"),
 "fi": ("Suomi", "Fince", "q w e r t y u i o p å / a s d f g h j k l ö ä / z x c v b n m", "s:š z:ž"),
 "da": ("Dansk", "Danca", "q w e r t y u i o p å / a s d f g h j k l æ ø / z x c v b n m", "e:é"),
 "no": ("Norsk", "Norveççe", "q w e r t y u i o p å / a s d f g h j k l ø æ / z x c v b n m", "e:é o:ò,ô"),
 "is": ("Íslenska", "İzlandaca", "q w e r t y u i o p ð / a s d f g h j k l æ ö / z x c v b n m þ", "a:á e:é i:í o:ó u:ú y:ý"),
 "pl": ("Polski", "Lehçe", Q, "a:ą c:ć e:ę l:ł n:ń o:ó s:ś z:ż,ź"), "cs": ("Čeština", "Çekçe", QZ, "a:á c:č d:ď e:ě,é i:í n:ň o:ó r:ř s:š t:ť u:ů,ú y:ý z:ž"),
 "sk": ("Slovenčina", "Slovakça", QZ, "a:á,ä c:č d:ď e:é i:í l:ľ,ĺ n:ň o:ô,ó r:ŕ s:š t:ť u:ú y:ý z:ž"),
 "hu": ("Magyar", "Macarca", "q w e r t z u i o p ő / a s d f g h j k l é á / y x c v b n m ü ö", "u:ú,ű,ü o:ó,ő,ö i:í ü:ű ö:ő"),
 "ro": ("Română", "Rumence", Q, "a:ă,â i:î s:ș t:ț"), "hr": ("Hrvatski", "Hırvatça", "q w e r t z u i o p š / a s d f g h j k l č ć / y x c v b n m đ ž", ""),
 "sl": ("Slovenščina", "Slovence", "q w e r t z u i o p š / a s d f g h j k l č / y x c v b n m ž", "c:ć d:đ"),
 "sq": ("Shqip", "Arnavutça", Q, "e:ë c:ç"), "et": ("Eesti", "Estonca", "q w e r t y u i o p ü / a s d f g h j k l ö ä / z x c v b n m õ", "s:š z:ž"),
 "lv": ("Latviešu", "Letonca", Q, "a:ā c:č e:ē g:ģ i:ī k:ķ l:ļ n:ņ s:š u:ū z:ž"), "lt": ("Lietuvių", "Litvanca", Q, "a:ą c:č e:ę,ė i:į s:š u:ų,ū z:ž"),
 "ca": ("Català", "Katalanca", "q w e r t y u i o p / a s d f g h j k l ç / z x c v b n m", "a:à e:è,é i:í,ï o:ò,ó u:ú,ü l:l·l"),
 "gl": ("Galego", "Galiçyaca", "q w e r t y u i o p / a s d f g h j k l ñ / z x c v b n m", "a:á e:é i:í o:ó u:ú"),
 "eo": ("Esperanto", "Esperanto", Q, "c:ĉ g:ĝ h:ĥ j:ĵ s:ŝ u:ŭ"), "ga": ("Gaeilge", "İrlandaca", Q, "a:á e:é i:í o:ó u:ú"),
 "cy": ("Cymraeg", "Galce", Q, "a:â e:ê i:î o:ô u:û w:ŵ y:ŷ"), "mt": ("Malti", "Maltaca", "q w e r t y u i o p ż / a s d f g h j k l ħ / z x c v b n m ġ ċ", "a:à e:è i:ì o:ò u:ù"),
 "ht": ("Kreyòl ayisyen", "Haiti Kreyolu", Q, "e:è o:ò a:à"), "id": ("Indonesia", "Endonezce", Q, ""), "ms": ("Melayu", "Malayca", Q, ""),
 "tl": ("Filipino", "Filipince", "q w e r t y u i o p / a s d f g h j k l ñ / z x c v b n m", ""), "sw": ("Kiswahili", "Svahili", Q, ""),
 "vi": ("Tiếng Việt", "Vietnamca", Q, "a:ă,â,á,à,ả,ã,ạ d:đ e:ê,é,è,ẻ,ẽ,ẹ i:í,ì,ỉ,ĩ,ị o:ô,ơ,ó,ò,ỏ,õ,ọ u:ư,ú,ù,ủ,ũ,ụ y:ý,ỳ,ỷ,ỹ,ỵ"),
 "ru": ("Русский", "Rusça", "й ц у к е н г ш щ з х / ф ы в а п р о л д ж э / я ч с м и т ь б ю", "е:ё ь:ъ"),
 "uk": ("Українська", "Ukraynaca", "й ц у к е н г ш щ з х ї / ф і в а п р о л д ж є / я ч с м и т ь б ю", "г:ґ ь:'"),
 "be": ("Беларуская", "Belarusça", "й ц у к е н г ш ў з х / ф ы в а п р о л д ж э / я ч с м і т ь б ю", "е:ё ь:'"),
 "bg": ("Български", "Bulgarca", "я в е р т ъ у и о п ч / а с д ф г х й к л ш щ / з ь ц ж б н м ю", "и:ѝ"),
 "mk": ("Македонски", "Makedonca", "љ њ е р т ѕ у и о п ш / а с д ф г х ј к л ч ќ / з џ ц в б н м ѓ ж", "е:ѐ и:ѝ"),
 "el": ("Ελληνικά", "Yunanca", "ς ε ρ τ υ θ ι ο π / α σ δ φ γ η ξ κ λ / ζ χ ψ ω β ν μ", "ε:έ υ:ύ,ϋ,ΰ ι:ί,ϊ,ΐ ο:ό α:ά η:ή ω:ώ"),
 "ka": ("ქართული", "Gürcüce", "ქ წ|ჭ ე რ|ღ ტ|თ ყ უ ი ო პ / ა ს|შ დ ფ გ ჰ ჯ|ჟ კ ლ / ზ|ძ ხ ც|ჩ ვ ბ ნ მ", ""),
 "ar": ("العربية", "Arapça", "ض ص ث ق ف غ ع ه خ ح ج / ش س ي ب ل ا ت ن م ك ط / ذ ء ؤ ر ى ة و ز ظ د", "ا:أ,إ,آ,ٱ ي:ئ,ى ه:ة و:ؤ ل:لا ك:گ ف:ڤ ب:پ ج:چ ت:ة ء:َ,ِ,ُ,ّ,ْ,ً,ٍ,ٌ"),
 "fa": ("فارسی", "Farsça", "ض ص ث ق ف غ ع ه خ ح ج چ / ش س ی ب ل ا ت ن م ک گ / ظ ط ژ ز ر ذ د پ و ئ", "ا:آ,أ,إ ه:هٔ,ة و:ؤ ی:ي ک:ك"),
 "ur": ("اردو", "Urduca", "ق|ْ و|ؤ ع|ٰ ر|ڑ ت|ٹ ے|َ ء|ئ ی|ِ ہ|ۃ پ|ُ / ا|آ س|ص د|ڈ ف|أ گ|غ ھ|ح ج|ض ک|خ ل|ٖ / ز|ذ ش|ژ چ|ث ط|ظ ب|ً ن|ں م|٘", ""),
 "he": ("עברית", "İbranice", "ק ר א ט ו ן ם פ / ש ד ג כ ע י ח ל ך ף / ז ס ב ה נ מ צ ת ץ", "ש:₪ ג:ג' ז:ז' צ:צ'"),
 "hi": ("हिन्दी", "Hintçe", inscript(0x900), HINT), "mr": ("मराठी", "Marathi", inscript(0x900), HINT + " ल:ऴ"),
 "bn": ("বাংলা", "Bengalce", "ৌ|ঔ ৈ|ঐ া|আ ী|ঈ ূ|ঊ ব|ভ হ|ঙ গ|ঘ দ|ধ জ|ঝ ড|ঢ / ো|ও ে|এ ্|অ ি|ই ু|উ প|ফ র|ৃ ক|খ ত|থ চ|ছ ট|ঠ / ং|ঁ ম|ণ ন|ঞ ড়|ঢ় ল|ঋ স|শ য়|ষ য|ঃ", "ত:ৎ"),
 "gu": ("ગુજરાતી", "Güceratça", inscript(0xA80), ""), "ta": ("தமிழ்", "Tamilce", inscript(0xB80), ""), "te": ("తెలుగు", "Teluguca", inscript(0xC00), "ే:ె,ఎ ో:ొ,ఒ"),
 "kn": ("ಕನ್ನಡ", "Kannada", inscript(0xC80), "ೇ:ೆ,ಎ ೋ:ೊ,ಒ"),
 "th": ("ไทย", "Tayca", "ๅ|๑ /|๒ _|๓ ภ|๔ ถ|ู ุ|฿ ึ|๕ ค|๖ ต|๗ จ|๘ ข|๙ ช|๐ / ๆ|ฎ ไ|ฑ ำ|ธ พ|ํ ะ|๊ ั|ณ ี|ฯ ร|ญ น|ฐ ย|ฅ บ|ฃ ล|\" / ฟ|ฤ ห|ฆ ก|ฏ ด|โ เ|ฌ ้|็ ่|๋ า|ษ ส|ศ ว|ซ ง|. / ผ|( ป|) แ|ฉ อ|ฮ ิ|ฺ ื|์ ท|? ม|ฒ ใ|ฬ ฝ|ฦ", ""),
 "ko": ("한국어", "Korece", "ㅂ|ㅃ ㅈ|ㅉ ㄷ|ㄸ ㄱ|ㄲ ㅅ|ㅆ ㅛ ㅕ ㅑ ㅐ|ㅒ ㅔ|ㅖ / ㅁ ㄴ ㅇ ㄹ ㅎ ㅗ ㅓ ㅏ ㅣ / ㅋ ㅌ ㅊ ㅍ ㅠ ㅜ ㅡ", ""),
 "zh": ("中文", "Çince", Q, ""), "ja": ("日本語", "Japonca", "q w e r t y u i o p / a s d f g h j k l ー / z x c v b n m", ""),
}
def duzen():
    kucuk = lambda s: s
    j = {l: {"ad": a, "tr": t, "sira": [r.split() for r in d.split(" / ")], "uzun": {p.split(":", 1)[0]: p.split(":", 1)[1].split(",") for p in (u.split() if u else [])}} for l, (a, t, d, u) in DUZEN.items()}
    (A / "duzen.json").write_text(json.dumps(j, ensure_ascii=False, separators=(",", ":")), encoding="utf8"); print("düzen", len(j))
    for l in ("hi", "gu", "ta", "te", "kn"): print(l, DUZEN[l][2])

if __name__ == "__main__":
    (A / "dict").mkdir(exist_ok=True)
    for ad in sys.argv[2:] or ["emoji", "mutfak", "cince", "japonca", "duzen"]: globals()[ad]()
