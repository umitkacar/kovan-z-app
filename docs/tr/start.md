# Başlangıç: ajanlarınız iPhone'unuzda

[English](../start.md)

Bir kez, yaklaşık on dakika sürer. Sonrasında uygulamayı açmanız yeterli.

<!-- until the App Store has it -->
> **Şimdilik Xcode kurulu bir Mac gerekiyor.** Uygulama bugün iPhone'a yalnızca oradan, kabloyla yüklenebiliyor: [nasıl yapılır](develop.md#uygulamayı-telefona-yükleyin); bu da birkaç dakika daha ister. Yalnızca Linux yüklü bir bilgisayarınız varsa bilgisayar tarafını kurabilirsiniz; telefon, uygulama App Store'a gelene kadar bekler.
<!-- /until the App Store has it -->

**Gerekenler**
- KOVAN ve Claude Code kurulu bir Mac ya da Linux bilgisayar, ya da KOVAN içinde çalışan başka bir ajan: [sıfırdan, satır satır](https://github.com/umitkacar/kovan-z/blob/main/docs/tr/from-zero.md);
- o bilgisayarda Python 3.11 ya da sonrası ve Git (Mac'te: `brew install python`, Ubuntu'da: `sudo apt install git`);
- iOS 17 ya da sonrasını kullanan, uygulamanın yüklü olduğu bir iPhone;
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
- ~/.claude içindeki bir dosyayı, yapacağın değişikliği bana göstermeden
  değiştirme.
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

Evde, kendi ağınızda:

```sh
kovan-app serve -L kovan --host lan
```

Bilgisayarda da telefonda da Tailscale varsa, dışarıdan da:

```sh
kovan-app serve -L kovan
```

`kovan not found` mı yazıyor? KOVAN'ın kurulumu PATH'inize dokunmaz. `kovan`'ın yerini kabuğunuza bir kez söyleyin, sonra yeni bir pencere açın: `echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.zshrc` (Ubuntu'da `~/.bashrc`). Ya da programın yerini verin: satırınıza `--kovan ~/.local/bin/kovan` ekleyin (kurulum, yolu en sonda yazdı).

Bu pencere açık kalsın. Mac'te başa `caffeinate -is` eklerseniz bilgisayar uyumaz: `caffeinate -is kovan-app serve -L kovan --host lan`. Ubuntu masaüstünde Ayarlar, Güç bölümünden otomatik askıya almayı kapatın. Uyuyan bilgisayar telefona yanıt veremez.

Ubuntu'nun güvenlik duvarını açtıysanız, izin vermeden telefon bilgisayarı bulamaz: [tek satır](troubleshooting.md#bilgisayarda).

## 3. Kodu gösterin

İkinci bir pencerede; pencereyi büyütün: kod, yeni açılan bir pencereden daha çok yer ister. Pencere küçükse program ne kadar büyük olması gerektiğini söyler; yer açılınca kod kendiliğinden görünür.

```sh
kovan-app pair
```

## 4. Okutun

iPhone'da Kovan-Z'yi açın, **Eşleştirme kodunu okut** düğmesine dokunun, kamera ve yerel ağ iznini verin. İki ekranda aynı altı rakam görünür. Bilgisayar, bu telefonun okuyup yazmasına izin verip vermediğinizi sorar: `y` ile yanıtlayın.

**Hepsi bu.** Ajanlarınız arı olarak görünür. Uygulama açıkken, biri sizi beklediğinde kraliçe çağırır. Bir arıya dokunun, terminaline bakın. Sekiz ya da daha çok ajanınız varsa listenin üstünde **Ajan ara** durur.

**Birden çok bilgisayarınız mı var?** Her birini aynı yolla eşleştirin; en çok sekiz olur. Aynı anda biri açıktır: değiştirmek için kovanın üstündeki adına dokunun. Yazdıklarınız yalnızca adı orada duran bilgisayara gider. Birincisi [telefonu ötekilere de götürebilir](start.md#i̇kinci-bilgisayar-kod-okutmadan).

**Yalnızca izlediğiniz bilgisayar.** KOVAN, dışarıdan kimsenin yazmayacağı biçimde ayarlanabilir. Uygulama bunu ajanın yanında söyler. Orada okuyabilir ve ajanın sorularını yanıtlayabilirsiniz, yazamazsınız.

## Bilgisayar yeniden başlayınca

Bir terminal açıp 2. adımdaki satırı çalıştırın. Eşleşmiş telefonlar eşleşmiş kalır. Kovan o sırada boştur: ilk ajanı telefondan başlatın ya da bilgisayarda `kovan start` yazın. KOVAN orada eski pencerelerinizi geri getirsin mi diye sorar: <kbd>Enter</kbd> getirir, içlerindeki ajanları başlatmaz. Her pencerenin yanında, içindeki ajanı kaldığı yerden sürdüren satır durur, örneğin `claude --continue`.

## Telefonda İzin ver ve Reddet

Claude Code sorularını telefonunuza iletebilir. Bunun için bir ayar gerekir ve onu siz eklersiniz:

```sh
kovan-app hook --print claude
```

Bu komut birkaç satır yazar, hiçbir şeyi değiştirmez. Satırları bilgisayardaki `~/.claude/settings.json` dosyasına, orada duranların yanına koyun. Dosyada `hooks` bölümü zaten varsa yalnız içindeki `PermissionRequest` bölümünü ekleyin. Bundan sonra başlattığınız Claude Code oturumları telefonda **İzin ver** ve **Reddet** gösterir. Soru bilgisayarda da durur; ilk yanıt geçerlidir. Yardımcı bir ajanın sorusu önce telefonda bekler; biri bilgisayarda o ajanın penceresini kullanınca ekrana da gelir.

Bu ayar olmadan, telefondan da terminalde yanıtlarsınız.

## Çalışan bir ajana yazma

Her zamanki gibi yazın. Ajan çalışırken bilgisayarınız mesajı saklar ve ajan hazır olunca ona iletir; en çok iki saat bekletir. Ne zamana kadar beklediği sayfada yazar. Telefonu kilitleyebilir ya da uygulamayı kapatabilirsiniz. Siz yazdıktan sonra ajan yeni bir şey söylediyse, mesajı saat kaçta yazdığınız ona bildirilir.

Ajana iletilemeyen mesaj geri gelir ve nedenini söyler. Ajanın sohbetinde ya da **Gelen** sekmesinde **Henüz ulaşmayanlar** başlığı altında durur; hiçbir şey kendiliğinden yeniden gönderilmez. Henüz gitmemiş bir mesajdan vazgeçtiyseniz satırını sola kaydırıp **Kaldır**'a dokunun; uygulama önce sorar.

Sayfada **O zamana kadar bu sohbeti açık tutun** yazıyorsa mesaj telefonunuzda bekler ve yalnızca sohbet açıkken gider. Bilgisayardaki `kovan-app` eskidir ya da bu ajan için saklayabileceği kadar, yani beş mesaj saklıyordur.

Gönderirken bağlantı koparsa uygulama bilgisayara mesajın ne olduğunu sorar. Kendiliğinden ikinci kez göndermez. Yanıt gelmezse mesajın ulaşmış olabileceğini söyler. O zaman yeniden göndermeden önce terminale bakın.

- **Geri al**, bilgisayar mesajı bırakınca yazdıklarınızı yazı alanına döndürür.
- **Şimdi gönder** beklemez. Ajan sözünü yarıda keser ve mesajınızı okur; çalışan bir komut arka planda sürer. Bu düğme Claude Code'da, bilgisayar onun sürümünü tanıyorsa görünür. Claude Code güncellendikten sonra görünmüyorsa bilgisayarda `kovan-app check --try` yazın. Komut, tuşu kendi açtığı bir ajanda, hesabınızı ve interneti kullanmadan dener. Yaklaşık beş, en çok on dakika sürer.

Ajan size bir şey sorarken ona mesaj gitmez. Önce sorusunu yanıtlayın.

## Mesajı sesle yazma

Sohbette yazı alanının yanındaki mikrofona dokunun ve konuşun. Sözler siz konuşurken yazı alanına gelir; bitirmek için yeniden dokunun, okuyun ve kendiniz gönderin. Telefon onları uygulamanın dilinde, kendi başına yazıya çevirir. Bunun için o dilde dikte açık olmalıdır: telefonun Ayarlar'ı, Genel, Klavye. [Sesinize ne olur](../privacy.md#gizlilik)

## Listeden komut seçme

Sohbette yazı alanının yanındaki `/` düğmesine dokunun ya da `/` yazın. Bu ajanın bildiği komutları görürsünüz: sizinkiler, projeninkiler ve eklentilerinkiler. Dokunduğunuz komut yazı alanına gelir; kendiniz gönderirsiniz. Projenin komutları projeyle birlikte gelir ve bazıları ajanın size sormadan işlem yapmasına izin verir: göndermeden önce ne olduğunu okuyun.

Az önce yazılmış bir komutu ajan birkaç saniye tanımayabilir. Claude Code'un `/compact` gibi kendi komutları listede yoktur; onları her zamanki gibi yazabilirsiniz.

## Fotoğraf ya da dosya gönderme

Ajanla sohbette yazı alanının yanındaki ataşa dokunun, en çok dört fotoğraf, PDF ya da metin dosyası seçin ve yanına bir cümle yazın. Telefon, fotoğraftan çekildiği yeri, zamanı ve kamera bilgisini çıkarır; PDF olduğu gibi gider.

Yeni bir işe de aynı yolla dosya ekleyebilirsiniz.

Gönderdiğinizi ajan okur. Yalnızca nereden geldiğini bildiğiniz dosyaları gönderin: bir PDF'de, hatta size gönderilmiş bir resimde bile ajana yazılmış talimatlar bulunabilir. [Bilgisayarınızda neler kalır](../privacy.md#gizlilik)

## Ajanınızdan dosya alma

Ajan, telefonunuzdaki sohbete bir PDF, resim ya da metin dosyası koyabilir. Bunu bir kez öğretmeniz yeter: bilgisayarda `kovan-app give --print claude` komutunu çalıştırın ve yazdığı satırları `~/.claude/CLAUDE.md` dosyasına ekleyin. Claude Code'un yeni açılan oturumları bunu bilir.

Sonra sohbette isteyin: "Bunu PDF yap ve telefonuma ver." Dosya bir kart olarak gelir. Dokununca yüklenir ve açılır; kaydetmek ya da paylaşmak size kalır. Bilgisayar kendi kopyasını en çok yedi gün tutar. [Neyin nerede kaldığı](../privacy.md#gizlilik)

## Neyin değiştiğini görme

Ajanın sayfasında üstteki menüyü açıp **Bu klasördeki değişiklikler**'e dokunun. Git'teki son commit'ten bu yana hangi dosyaların değiştiğini görürsünüz; birine dokununca satırları açılır. Burada yalnızca okursunuz: telefondan hiçbir şey commit'e hazırlanmaz, geri alınmaz ya da commit edilmez.

Bilmeniz gereken üç şey var. Git neyin değiştiğini bilir, kimin değiştirdiğini bilmez; değişikliklerin hepsi bu ajandan olmayabilir. Ajanın commit ettikleri listede görünmez. `.env` gibi çoğu zaman gizli bilgi taşıyan dosyaların yalnızca adı görünür, satırları görünmez; onlara bilgisayarda bakın. Bu sayfa, Git ile tutulan bir klasörde çalışan Claude Code içindir.

## Hangi ajanların işi bitti?

**Gelen** sekmesinde en üstte sizi bekleyenler, altında **Haberler** başlığıyla işi bitenler durur. Sayfasını açtığınız ajan Haberler'den kalkar. İsterseniz satırındaki **Gördüm** ya da başlığın yanındaki **Hepsini gördüm** düğmesine dokunun; **Geri al** bunu geri alır. Yeni bir iş bitirdiğinde, uygulama o sırada kapalı olsa bile, yeniden görünür. Sizi bekleyen ajan, siz yanıtlayana kadar listede kalır.

Bu, Claude Code ve Codex için çalışır; başka bir ajan yeniden çalışmaya başlayana kadar Haberler'de kalır. Neyi gördüğünüzü her telefon kendisi aklında tutar.

## Evde ve dışarıda

Evde telefon, bilgisayarınızla kendi Wi-Fi ağınız üzerinden doğrudan konuşur. Dışarıda, size özel bir ağ olan [Tailscale](https://tailscale.com) üzerinden bağlanır: telefonda da bilgisayarda da açık kalsın. Kovan-Z birinden ötekine kendisi geçer, bir kez eşleştirmeniz yeter. İki yol için çalışan sunucuyu kapatın (penceresinde <kbd>Ctrl</kbd>+<kbd>C</kbd>; ajanlarınız çalışmayı sürdürür) ve iki adresle yeniden başlatın; ikincisini `tailscale ip -4` gösterir:

```sh
kovan-app serve -L kovan --host lan --host 100.64.0.10
```

SSH gerekmez, arada bize ait bir sunucu da yoktur. Bağlantı iki yolda da telefondan bilgisayarınıza kadar şifrelidir. Tailscale ikisinin birbirini bulmasına yardım eder; doğrudan yol yoksa sunucuları, okuyamadığı şifreli veriyi iletir.

## İkinci bilgisayar, kod okutmadan

Telefonunuzun eşleştiği bilgisayar, telefonu başka bir bilgisayarınıza götürebilir. Kod okutmak için oraya gitmeniz gerekmez.

Önce üç şey hazır olmalı:
- `kovan-app serve` iki bilgisayarda da çalışıyor ve telefon ikisine de ulaşabiliyor: aynı Wi-Fi'da ya da Tailscale üzerinden.
- Birinci bilgisayar ikincisine SSH ile, parola sorulmadan ve orada `kovan-app` çalıştıran hesapla giriyor. Birincide deneyin: `ssh -o BatchMode=yes studio true` hiçbir şey yazmadan bitmeli. `studio` yerine `~/.ssh/config` dosyanızdaki ad ya da `siz@192.168.0.20` gelir.
- Birinci bilgisayardaki bir dosyada ikincisinin adı yazıyor. `kovan machines` için böyle bir dosyanız zaten var mı? Onu kullanın. Yoksa:

```sh
mkdir -p ~/.config/kovan-app
cat >> ~/.config/kovan-app/machines.toml <<'END'

[[machine]]
name = "studio"
ssh = "studio"
input = true
END
chmod 600 ~/.config/kovan-app/machines.toml
```

`name` telefonda görünen addır, `ssh` ise `ssh` komutunun ardına yazdığınızdır. `input = true`, orada yazmak istediğinizi söyler. Bu satır yoksa bilgisayar yalnız izlenir ve telefona önerilmez.

Bir bilgisayar daha eklemek için iki adı da değiştirip bu satırları yeniden çalıştırın: Yenisi alta eklenir, yazılı olanlar kalır. Bir ad yalnız bir kez geçebilir.

Şimdi birinci bilgisayarda çalışan sunucuyu kapatın (penceresinde <kbd>Ctrl</kbd>+<kbd>C</kbd>; ajanlarınız çalışmayı sürdürür) ve bu dosyayla yeniden başlatın. 2. adımda kullandığınız `--host lan` gibi ekleri yine yazın:

```sh
kovan-app serve -L kovan --machines ~/.config/kovan-app/machines.toml
```

**Telefonda** **Ayarlar**, **Bilgisayarlar**'ı açın. (Zaten iki bilgisayarınız varsa kovanın üstündeki ada dokunmak da oraya götürür.) Birinci bilgisayarın adını taşıyan "bunları tanıyor" başlığının altında öteki durur. Ona, sonra **Ekle: studio** düğmesine dokunun; yüzünüzü gösterin ya da telefonun parolasını girin. İkinci bilgisayarda kimsenin `y` yanıtı vermesi gerekmez.

**Neye güveniyorsunuz:** Telefon, ikinci bilgisayarın sizin olduğuna birincisi öyle söylediği için inanır. Birincisinden emin değilseniz bunun yerine ikincisinin ekranındaki kodu okutun.

**Geri almak için**, ikinci bilgisayarda:

| Yazın | Ne yapar |
| --- | --- |
| `kovan-app devices` | her telefonu, kimliğini ve onu kimin getirdiğini gösterir |
| `kovan-app revoke DEVICE_ID` | bu telefonun erişimi hemen kesilir |
| `kovan-app revoke --introduced-by NAME` | bu bilgisayarın getirdiklerinin hepsinin erişimi kesilir |
| `kovan-app introductions off` | artık kimse telefon getiremez |

Birinci bilgisayardan çıkardığınız telefon, siz onu orada da çıkarana kadar ikincisinde kalır; birincideki `revoke` nerede kaldığını söyler. `introductions off` bir duvar değildir: o bilgisayara SSH ile girebilen biri onu yeniden açabilir.

## Kaldırmak isterseniz

1. Telefonda: Ayarlar, **Bağlantı ayrıntıları**, **Bu telefonun eşleştirmesini kaldır**. Bunu uygulamayı silmeden önce yapın; iOS eşleştirme bilgisini tutabilir.
2. İzin ver ve Reddet için ayarı eklediniz mi? Önce `~/.claude/settings.json` içinden `kovan-app` yazan `PermissionRequest` bölümünü çıkarın; yoksa Claude Code artık olmayan bir programı çağırır. `kovan-app give --print claude` komutunun satırlarını `~/.claude/CLAUDE.md` dosyasına eklediyseniz onları da çıkarın.
3. `kovan-app serve` penceresini kapatın.
4. `~/kovan-app` klasörünü ve `~/.local/bin/kovan-app` dosyasını silin. Eşleştirmeler, işler ve dosyalar `~/.local/state/kovan-app` klasöründedir: onu da silin. `serve`'ü `--state-dir` ile başlattıysanız ya da `XDG_STATE_HOME` kullanıyorsanız oradadır.

Başka bir şey mi oldu? Her iletinin yanıtı [Sorun giderme](troubleshooting.md) sayfasında.

Sonrası: sunucuyu açık tutmak, [Mac'te](run-on-mac.md) ya da [Linux'ta](run-on-linux.md) · [eşleştirme sizi nasıl korur](pairing.md) · [gizlilik](../privacy.md#gizlilik)
