# Başlangıç: ajanlarınız iPhone'unuzda

[English](../start.md)

Bir kez, yaklaşık on dakika sürer. Sonrasında uygulamayı açmanız yeterli.

**Gerekenler**
- KOVAN kurulu bir Mac ya da Linux bilgisayar ve içinde çalışan bir ajan: [sıfırdan, satır satır](https://github.com/umitkacar/kovan-z/blob/main/docs/tr/from-zero.md);
- o bilgisayarda Python 3.11 ya da sonrası (Mac'te: `brew install python`);
- iOS 17 ya da sonrasını kullanan bir iPhone. Uygulama henüz App Store'da değil: Xcode kurulu bir Mac ile [telefonunuza yükleyin](../develop.md#put-the-app-on-a-phone);
- ikisi aynı Wi-Fi ağında ya da ikisinde de [Tailscale](https://tailscale.com) açık. Tailscale evden uzakta da çalışır.

## Bilgisayardaki işi ajanınız yapsın

Şunu Claude Code'a ya da Codex'e yapıştırın:

```text
Kovan-Z'nin bilgisayar tarafını benim için kur. Önce şu sayfayı oku,
1. ve 2. adımı yap:
https://raw.githubusercontent.com/umitkacar/kovan-z-app/main/docs/tr/start.md

- Önce KOVAN kurulu olmalı. Yoksa şu sayfayı oku:
  https://raw.githubusercontent.com/umitkacar/kovan-z/main/docs/tr/from-zero.md
- Her komutu, neyi değiştireceğiyle birlikte, çalıştırmadan önce
  bana göster.
- Önce neyin kurulu olduğuna bak, yalnızca eksikleri kur.
- sudo isteyen her şeyi ben çalıştırırım: komutu ver, sonra bekle.
- ~/.claude içindeki hiçbir dosyayı bana göstermeden değiştirme.
- "kovan-app serve" kendi penceresinde açık kalmalı. Satırı söyle,
  orada ben başlatırım.
- "kovan-app pair" komutunu bana bırak: bir kod gösterir, altı rakamı
  ben karşılaştırıp y yazarım. O kodu hiçbir zaman yazma ya da saklama.
- Hiçbir korumayı kapatma: izin kipi, güvenlik duvarı, anahtarlık. Bir
  adım bunu gerektiriyor gibiyse dur ve bana söyle.
- Bir adım olmazsa dur ve bana mesajı göster.
```

## 1. Küçük sunucuyu indirin

Bilgisayarınızda çalışır ve yalnızca kendi telefonlarınıza yanıt verir.

```sh
git clone https://github.com/umitkacar/kovan-z-app.git ~/kovan-app
mkdir -p ~/.local/bin
printf '#!/bin/sh\nexec python3 "$HOME/kovan-app/server/kovan-app" "$@"\n' > ~/.local/bin/kovan-app
chmod +x ~/.local/bin/kovan-app
```

`kovan-app --help` yanıt vermeli. `command not found` mu yazıyor? Terminaliniz klasörü henüz tanımıyor. Bir kez: `echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.zshrc` (Ubuntu'da `~/.bashrc`), sonra yeni bir terminal penceresi.

## 2. Başlatın

```sh
kovan-app serve -L kovan
```

`kovan not found` mı yazıyor? KOVAN'ın kurulumu PATH'inize dokunmaz. `kovan`'ın yerini kabuğunuza bir kez söyleyin, sonra yeni bir pencere açın: `echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.zshrc`. Ya da programı adıyla verin: `kovan-app serve -L kovan --kovan ~/.local/bin/kovan` (kurulum, yolu en sonda yazdı).

Bu pencere açık kalsın. Mac'te başa `caffeinate -is` eklerseniz bilgisayar uyumaz: `caffeinate -is kovan-app serve -L kovan`.

Tailscale yoksa yalnızca evde kullanabilirsiniz: `kovan-app serve -L kovan --host lan`.

## 3. Kodu gösterin

İkinci bir pencerede:

```sh
kovan-app pair
```

## 4. Okutun

iPhone'da Kovan-Z'yi açın, **Eşleştirme kodunu okut** düğmesine dokunun, kamera ve yerel ağ iznini verin. İki ekranda aynı altı rakam görünür. Bilgisayar, bu telefonun okuyup yazmasına izin verip vermediğinizi sorar: `y` ile yanıtlayın.

**Hepsi bu.** Ajanlarınız arı olarak görünür. Uygulama açıkken, biri sizi beklediğinde kraliçe çağırır. Bir arıya dokunun, terminaline bakın.

## Telefonda İzin ver ve Reddet

Claude Code sorularını telefonunuza iletebilir. Bunun için bir ayar gerekir ve onu siz eklersiniz:

```sh
kovan-app hook --print claude
```

Bu komut birkaç satır yazar, hiçbir şeyi değiştirmez. Satırları bilgisayardaki `~/.claude/settings.json` dosyasına, orada duranların yanına koyun. Dosyada `hooks` bölümü zaten varsa yalnız içindeki `PermissionRequest` bölümünü ekleyin. Bundan sonra başlattığınız Claude Code oturumları telefonda **İzin ver** ve **Reddet** gösterir. Soru bilgisayarda da durur; ilk yanıt geçerlidir.

Bu ayar olmadan, telefondan da terminalde yanıtlarsınız.

## Fotoğraf ya da dosya gönderme

Ajanla sohbette yazı alanının yanındaki ataşa dokunun, en çok dört fotoğraf, PDF ya da metin dosyası seçin ve yanına bir cümle yazın. Telefon, fotoğraftan çekildiği yeri, zamanı ve kamera bilgisini çıkarır; PDF olduğu gibi gider.

Gönderdiğinizi ajan okur. Yalnızca nereden geldiğini bildiğiniz dosyaları gönderin: bir PDF'de, hatta size gönderilmiş bir resimde bile ajana yazılmış talimatlar bulunabilir. [Bilgisayarınızda neler kalır](../privacy.md#gizlilik)

## Evde ve dışarıda

Evde telefon, bilgisayarınızla kendi Wi-Fi ağınız üzerinden doğrudan konuşur. Dışarıda, size özel bir ağ olan [Tailscale](https://tailscale.com) üzerinden bağlanır: telefonda da bilgisayarda da açık kalsın. Kovan-Z birinden ötekine kendisi geçer, bir kez eşleştirmeniz yeter. İki yol için sunucuyu iki adresle başlatın; ikincisini `tailscale ip -4` gösterir:

```sh
kovan-app serve -L kovan --host lan --host 100.64.0.10
```

SSH gerekmez, arada bize ait bir sunucu da yoktur. Bağlantı iki yolda da telefondan bilgisayarınıza kadar şifrelidir. Tailscale ikisinin birbirini bulmasına yardım eder; doğrudan yol yoksa sunucuları, okuyamadığı şifreli veriyi iletir.

## Kaldırmak isterseniz

1. Telefonda: Ayarlar, **Bu telefonun eşleştirmesini kaldır**.
2. İzin ver ve Reddet için ayarı eklediniz mi? Önce `~/.claude/settings.json` içinden `kovan-app` yazan `PermissionRequest` bölümünü çıkarın; yoksa Claude Code artık olmayan bir programı çağırır.
3. `kovan-app serve` penceresini kapatın.
4. `~/kovan-app` klasörünü ve `~/.local/bin/kovan-app` dosyasını silin. Eşleştirmeler, işler ve dosyalar `~/.local/state/kovan-app` klasöründedir: onu da silin.

Başka bir şey mi oldu? Her iletinin yanıtı [Sorun giderme](troubleshooting.md) sayfasında.

Sonrası: [sunucuyu açık tutmak](../run-on-mac.md) · [eşleştirme sizi nasıl korur](../pairing.md) (İngilizce) · [gizlilik](../privacy.md#gizlilik)
