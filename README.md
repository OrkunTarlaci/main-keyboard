# Main Keyboard

Android 12 ve üzeri için klavye. POCO X7 Pro (HyperOS 4, Android 17) için yazıldı.

- 59 dilde düzen ve kelime önerisi. Çince pinyin, Japonca romaji, Korece hangul, Vietnamca telex ile yazılır.
- Otomatik düzeltme, sonraki kelime önerisi, kaydırarak yazma. Öğrenilen kelimeler telefondan çıkmaz.
- Sesle yazma telefonun konuşma tanıma hizmetiyle, mümkünse çevrimdışı. Arka plandaki kısık sesleri yok sayar; açılış sesi kısılıp kapatılabilir.
- Çeviri çubuğu: iki dilden hangisine dokunursan klavye o dile geçer. Yazarken çeviri telefonda yapılır (ML Kit). Google simgesi metni Google Çeviri uygulamasında açar.
- Kaydırarak yazma: parmak gezerken kelime şeritte canlı görünür.
- Uygulama alanın dilini bildirirse (Google Çeviri gibi) klavye o dile kendiliğinden geçer.
- Unicode 18'e kadar bütün emojiler, emoji birleştirme.
- Bitwarden gibi şifre yöneticilerinin önerileri klavyenin üst şeridinde çıkar.
- Pano geçmişi, metin düzenleme, tek el, kayan klavye, temalar.

## Kurulum

Son sürümü [Releases](https://github.com/OrkunTarlaci/main-keyboard/releases) sayfasından indir. Uygulamayı açınca klavyeyi açma ve seçme adımları en üstte çıkar. Sonraki sürümler Ayarlar > Güncelleme bölümünden kurulur; aynı anahtarla imzalanmamış dosya kurulmaz.

Gboard'daki kişisel sözlük: Gboard > Sözlük > Kişisel sözlük > Dışa aktar. Çıkan dosyayı Main Keyboard > Sözlük > Gboard sözlüğünü al ile seç.

## İzinler

- **Mikrofon:** sesle yazma. İlk kullanımda sorulur.
- **İnternet:** çeviri dillerini, birleşik emoji çizimlerini ve güncellemeleri indirmek için. Yazılanlar gönderilmez.

## Derleme

```
./gradlew testDebugUnitTest assembleRelease
```

Sürüm imzası `~/.android/sade-release.properties` dosyasından okunur (`storeFile`, `storePassword`, `keyAlias`). Dosya yoksa APK imzasız çıkar. Sözlükler ve emoji listesi `araclar/` altındaki betiklerle üretilir.

Yeni sürüm: `app/build.gradle.kts` içinde `versionCode` ve `versionName` değerlerini artır, sonra `yayinla.ps1` betiğini çalıştır.

## Veri kaynakları

| Veri | Kaynak | Lisans |
|---|---|---|
| Kelime sıklıkları | [FrequencyWords](https://github.com/hermitdave/FrequencyWords), OpenSubtitles / OPUS | CC BY-SA 4.0 |
| Kelime ve kelime çiftleri | Vikipedi | CC BY-SA 4.0 |
| Cümleler | Tatoeba | CC BY 2.0 |
| Çince | jieba, pinyin-data | MIT |
| Japonca | Mozc | BSD-3-Clause |
| Tayca | PyThaiNLP | Apache-2.0 / CC0 |
| Dil düzenleri | FlorisBoard | Apache-2.0 |
| Emoji adları | Unicode CLDR | Unicode License |
| Emoji yazı tipi | Noto Color Emoji | OFL 1.1 |
| Simgeler | Material Symbols | Apache-2.0 |

`app/src/main/assets/dict` altındaki sözlükler CC BY-SA 4.0 ile paylaşılır. Birleşik emoji çizimleri Google'a aittir; uygulama onları Google'ın sunucusundan gösterir, depoda yer almazlar.
