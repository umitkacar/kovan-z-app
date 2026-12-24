# Telefonu bilgisayarınızla eşleştirme

Aceleniz mi var? [Başlangıç](start.md) dört adımı, [Sorun giderme](troubleshooting.md) her iletiyi anlatır. Bu sayfa eşleştirmenin nasıl çalıştığını açıklar.

KOVAN'ın telefon uygulaması Kovan-Z (İngilizcede Hive-Z), KOVAN oturumlarınızı, sizi bekleyenleri ve canlı terminalleri iPhone'da gösterir; izin verirseniz onlara yazar. Eşleştirme yaklaşık bir dakika sürer ve her telefon için bir kez yapılır. Yazma özelliğinden önce eşleştirilmiş bir telefon yalnızca izler; yazmak için bir kez daha eşleştirin.

## Başlamadan önce

- Bilgisayarda KOVAN kurulu olmalı ve bir oturum çalışmalı. Örneğin `kovan start --detach main`, KOVAN'ın `kovan` adlı kendi sunucusunu kullanır.
- Bu deponun küçük sunucusu ve `kovan-app` komutu, [Başlangıç](start.md#1-küçük-sunucuyu-indirin) sayfasındaki gibi kurulmuş olmalı.
- OpenSSL ile derlenmiş Python 3.11 ya da sonrası (örneğin Homebrew'dan). macOS'un `/usr/bin/python3` programı yetmez; komut bunu size söyler.
- En iyisi: bilgisayar da telefon da Tailscale ağınızda olsun. Tailscale yoksa ikisi aynı özel ağda olmalı; sunucuyu `--host` ve bilgisayarın yerel ağ adresiyle başlatırsınız.

## Adımlar

1. **Bilgisayarda sunucuyu başlatın** ve açık bırakın:

   ```sh
   kovan-app serve -L kovan
   ```

   Hizmet verdiği adresi ve sertifikanın SHA-256 parmak izini yazar. `-L AD` ya da `-S YOL`, telefonun hangi KOVAN sunucusunu okuyacağını belirler; oturumlarınızı listeleyeni kullanın (`kovan -L kovan inbox --all --json` onları gösterir). `-L` ve `-S` yoksa tmux'un varsayılan sunucusu okunur: telefon eşleşir ama oturum göstermez.

2. **İkinci bir terminalde eşleştirme kodunu gösterin:**

   ```sh
   kovan-app pair
   ```

   Bir QR kod çıkar. Bir kez ve 5 dakika geçerlidir. Büyük bir pencere ister; sığmazsa program ne kadar büyük olması gerektiğini söyler, pencereyi büyütün ya da `pair --png DOSYA` ile resme yazdırıp açın (resmi kimseye vermeyin). `pair`, sunucunun yanıt verip vermediğini denetlemez: birinci adımdaki pencere açık kalmalıdır.

3. **Telefonda Kovan-Z'yi açın, "Eşleştirme kodunu okut"a dokunup QR kodu okutun.** (Uygulamadaki alana yapıştırılan bir eşleştirme bağlantısı da olur.) Telefon kodun kimin olduğunu adı ve adresiyle gösterir; **Eşleştir**'e dokunun. Ardından 6 haneli bir kod gösterir, bilgisayarda da şu çıkar:

   ```
   A phone asks to pair: "<telefonun adı>". Check that the phone shows 123 456.
   Allow "<telefonun adı>" to read and type? [y/N]
   ```

   Soru, bu telefonun okumasına ve yazmasına izin verip vermediğinizdir. İki ekrandaki rakamlar aynıysa ve ad sizin telefonunuzsa `y` yazın. Uygulama oturumlarınızı açar.

Bilgisayarda bu yanıt verilmeden kimse QR kodla eşleşemez; aynı rakamlar, isteyenin sizin telefonunuz olduğunu gösterir. QR kodun fotoğrafı tek başına yetmez.

## Telefonu başka bir bilgisayar getirirse

Telefonunuzun eşleştiği bir bilgisayar, onu ikinci bir bilgisayara tanıtabilir: [nasıl yapılır](start.md#i̇kinci-bilgisayar-kod-okutmadan). Orada kimse `y` yazmaz. Bunun yerine üç şey vardır: birinci bilgisayar ikincisine sizin hesabınızla, SSH üzerinden girdiği için orada zaten her komutu çalıştırabilir; adını bir dosyaya siz yazmışsınızdır; telefon da yüzünüzü ya da parolanızı ister.

İkinci bilgisayar bunun için kendi kodunu verir. Kod bir kez, 90 saniye ve yalnızca anahtarı olan bir telefon için geçerlidir. Telefon sonra doğrudan onunla eşleşir ve her zamanki gibi sertifikasını saklar. Sertifikanın parmak izinin başını gösterir; ikinci bilgisayarda `kovan-app devices` aynı işaretleri gösterir. Bu bir yardımdır, kanıt değildir.

Hiçbir şeyin önleyemediği: yanlış ellerdeki birinci bilgisayar, ikincisi diye kendi bilgisayarını gösterebilir. Birincisinden emin değilseniz QR kodu okutun.

## Telefonları yönetme

| Yazın | Ne yapar |
| --- | --- |
| `kovan-app devices` | eşleşen telefonları gösterir: kimliği, adı, ne zaman eşleştiği, son görülmesi |
| `kovan-app revoke DEVICE_ID` | o telefonun erişimi hemen biter |

Telefonda Ayarlar, ardından Eşleştirmeyi kaldır: telefon bilgisayarı unutur ve ona ulaşmak için gerekenleri siler.

## Bir şey ters giderse

| Gördüğünüz | Nedeni | Yapmanız gereken |
| --- | --- | --- |
| `no Tailscale address found` | Bilgisayarda Tailscale kapalı. | Tailscale'i açın ya da kendi ağınız için `--host lan` ekleyin. |
| `only a private IPv4 address ... is allowed` | `--host` genel bir adres ya da "bütün adresler" demiş. | Tailscale ya da yerel ağ adresini kullanın. |
| Uygulama kodun süresinin dolduğunu ya da reddedildiğini söylüyor | 5 dakika geçti, biri `N` yazdı ya da kod kullanıldı. | `pair` komutunu yeniden çalıştırın. |
| Eşleşti ama oturum yok | `serve`, oturumlarınızın olduğu sunucuyu okumuyor. | `serve`'i onları listeleyen `-L`/`-S` ile yeniden başlatın. |
| Telefon bekliyor, bağlanmıyor | `serve` çalışmıyor; `pair` son sakladığı adresi gösterdi. | `serve`'i başlatın, sonra yeniden `pair`. |
| Uygulamada "Bilgisayara ulaşılamıyor" | Sunucu durdu, bilgisayar uyuyor ya da telefon ağdan çıktı. | `serve`'i yeniden başlatın ya da Tailscale'i bağlayın. Uygulama son bilgiyi, okunduğu saatle birlikte ekranda tutar. |
| Uygulama bilgisayarın sertifikasını reddediyor | Sertifika yeniden üretildi (durum klasörü silindi). | Telefonda eşleştirmeyi kaldırıp yeniden eşleştirin. Uygulama değişen bir sertifikayı asla kendiliğinden kabul etmez. |

## Ne nerede durur?

- **Bilgisayar**, sertifika anahtarını ve eşleşen telefonların listesini yalnızca sizin okuyabildiğiniz bir klasörde tutar. Her telefon için onu tanımaya yetecek kadarını saklar: erişim sözünün parmak izini ya da anahtarının açık yarısını.
- **Telefon**, eşleştirmeyi yalnızca bu telefona ait Anahtar Zinciri'nde tutar. Yazabilen bir telefonun, dışarı anahtar vermeyen Secure Enclave içinde kendi anahtarı vardır. Henüz göndermediğiniz mesaj da saklanır; ajanlarınızın yazdıkları saklanmaz.

Hepsi, kelimesi kelimesine: [Gizlilik](../privacy.md).

Uygulamanın arkasındaki API [contract.md](../contract.md) sayfasında (İngilizce).
