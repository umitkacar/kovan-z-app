# Sorun giderme

[English](../troubleshooting.md) · Gördüğünüz iletiyi bulun, yanında yazanı yapın.

**Önce üç hızlı kontrol.** Çoğu sorunu çözer.
1. Bilgisayar açık ve uyanık mı, `kovan-app serve` penceresi hâlâ duruyor mu?
2. Telefon ve bilgisayar aynı Wi-Fi ağında mı ya da ikisinde de Tailscale açık mı?
3. Yeniden okumak için kovanı aşağı çekip bırakın.

## Telefonda

| Gördüğünüz | Anlamı | Yapmanız gereken |
|---|---|---|
| `Bilgisayara ulaşılamıyor` | Sunucu penceresi kapalı, bilgisayar uykuda ya da telefon ağdan çıkmış. Ekranda son okuma, saatiyle birlikte durur. | Yukarıdaki üç kontrol. Uygulama kendisi de yeniden dener. |
| `Bilgisayar yanıt vermedi ya da bu koddaki bilgisayar değil.` | Sunucu çalışmıyor ya da kod başka bir başlatmadan kalmış. | Sunucu penceresine bakın, `kovan-app pair` komutunu yeniden çalıştırıp yeni kodu okutun. |
| `Eşleştirilmedi: bilgisayar reddetti, kodun süresi doldu ya da kodu başka bir telefon kullandı.` | Kod bir kez ve 5 dakika geçerlidir. | `kovan-app pair` komutunu yeniden çalıştırın. |
| `Yerel ağ iznini verin, eşleştirme sürecek` | iOS, uygulamanın bilgisayarınızla konuşup konuşamayacağını soruyor. | İzin verin. Hayır dediyseniz: Ayarlar, Gizlilik ve Güvenlik, Yerel Ağ bölümünde uygulamayı açın. |
| `Bu bilgisayarda KOVAN oturumu yok.` | Sunucu, ajanlarınızın kullandığından başka bir KOVAN'ı okuyor. | Oturumlarınızın kullandığı adla başlatın; çoğu zaman `kovan-app serve -L kovan`. `kovan -L kovan inbox --all --json` onları göstermeli. |
| `Canlı terminal için bilgisayarda daha yeni bir KOVAN gerekiyor.` | Bilgisayardaki KOVAN ya da sunucu uygulamadan eski. | KOVAN'ı güncelleyin, `git -C ~/kovan-app pull` çalıştırın, sunucuyu yeniden başlatın. |
| `Yalnızca izleme. Bilgisayardaki penceresinde birden çok panel var.` | Bölünmüş pencerede bir tuş yanlış ajana gidebilir. | Ajana kendi penceresini verin ya da bilgisayarda yazın. |
| `Yanıtınızı bekliyor.` yazıyor, İzin ver ve Reddet yok | Claude Code sorularını henüz iletmiyor ya da bu oturum ayardan önce başlamış. | [Ayarı ekleyin](start.md#telefonda-i̇zin-ver-ve-reddet) ve yeni bir oturum başlatın. O zamana dek terminalde yanıtlayın. Öteki ajanlarda bu düğmeler henüz yok. |
| `Bu soru yalnızca terminalde yanıtlanabilir.` | Evet ya da hayır denecek bir soru değil: size bir plan gösteriyor ya da seçim soruyor. | Dokunup terminali açın, orada yanıtlayın. |
| `Telefonun klavye ayarlarında bu dil için dikteyi açın, sonra yeniden deneyin.` | Telefon konuşmayı yazıya kendisi çevirir; bunun için o dilin telefonda olması gerekir. | Telefonun Ayarlar'ında Genel, Klavye: dikteyi açın ve dili seçin. Wi-Fi'da biraz bekleyip yeniden deneyin. |
| `Bu telefon bu dili kendi başına yazıya çeviremiyor; bu yüzden dinlemiyor.` | Telefonunuzda ya da iOS sürümünde bu dil yok. Uygulama sesinizi başka bir yere göndermez. | Yazın ya da klavyenin kendi mikrofon tuşunu kullanın; onda Apple'ın kuralları geçerlidir. |
| `Aralarında SSH'nin parolasız çalışıp çalışmadığına bakın.` | Birinci bilgisayar ikincisine giremedi ya da SSH bir şey sormak istedi. | Birinci bilgisayarda, dosyanızdaki adla `ssh -o BatchMode=yes studio true` yazın. Hiçbir şey yazmadan bitmeli. Ötekini henüz tanımıyorsa bir kez elle girin. Parolalı bir anahtar için sunucunun da tanıdığı bir SSH agent gerekir. |
| `ya da eski bir sürüm. Orada başlatın, sonra yeniden deneyin.` | İkinci bilgisayarda bu hesapla `kovan-app serve` çalışmıyor ya da sürümü bunu henüz yapamıyor. | Orada başlatın. Yeni sürüm için orada `git -C ~/kovan-app pull` çalıştırın, sonra yeniden başlatın. |
| `üzerinde bu yol kapatılmış. Bunun yerine kodunu okutun.` | Orada `kovan-app introductions off` yazılmış. | Kodunu okutun ya da orada `kovan-app introductions on` yazın. |
| Birinci bilgisayar ötekinin adını "artık tanımıyor" | Adı dosyadan çıkmış ya da `input = true` eksik. | `--machines` ile verdiğiniz dosyaya bakın, sonra kovanı aşağı çekin. |
| Harfler çok küçük ya da satırlar kesik | Bilgisayardaki pencere telefondan geniş. | İki parmağınızla yakınlaştırın, sürükleyin ya da telefonu yan çevirin. |

## Bilgisayarda

| Gördüğünüz | Anlamı | Yapmanız gereken |
|---|---|---|
| `command not found: kovan-app` | Bu pencere kısa adı henüz bilmiyor. | Yeni bir terminal penceresi açın ya da [1. adımı](start.md#1-küçük-sunucuyu-indirin) yineleyin. |
| `kovan not found: pass --kovan /absolute/path/to/kovan` | KOVAN'ın kurulumu PATH'inize dokunmaz; sunucu programı bulamıyor. | `echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.zshrc` (Ubuntu'da `~/.bashrc`), sonra yeni bir pencere. Ya da kurulumun yazdığı yolu `--kovan` ile verin. |
| `This computer's firewall is on.` | Ubuntu'nun güvenlik duvarı, siz izin verene kadar hiçbir telefonu içeri almaz. Telefonda `Bilgisayara ulaşılamıyor` ya da bilgisayarın yanıt vermediği yazar; bilgisayarın kendisinde `curl` yine de çalışır. Daha eski bir sunucu bunu söylemez: `sudo ufw status` ile bakın. | `sudo ufw allow from 192.168.0.0/24 to any port 8765 proto tcp`; `192.168.0.0/24` yerine kendi ağınızı yazın (`ip -4 addr` çıktısında `inet` yanında yazar; `127.0.0.1` satırı değil), port için de sunucunun söylediği sayıyı. Geri almak için: `sudo ufw delete` ve aynı satırın devamı. Başka bir güvenlik duvarı, örneğin Fedora'daki `firewalld`, telefonu aynı biçimde durdurur; `kovan-app` onu görmez. |
| `needs Python 3.11+ built with OpenSSL` | Bu, macOS ile gelen eski Python. | `brew install python`, sonra yeni bir terminal penceresi. |
| `port ... cannot be opened` | Bu portu başka bir program kullanıyor ya da kendi klasörüyle başka bir `kovan-app serve` çalışıyor. | Çalışanı kullanın ya da başka bir port verin: `--port 8766` ekleyin ve yeniden eşleştirin. |
| `no Tailscale address found` | Tailscale kapalı. | Tailscale'i açın ya da kendi ağınız için `--host lan` ekleyin. |
| `this window is too small for the code` | Yeni açılan terminal penceresi çoğu zaman kod için kısa kalır; kamera yarım kodu okuyamaz. | Pencereyi büyütün, kod kendiliğinden çıkar. Ya da `kovan-app pair --png kod.png` yazıp resmi açın. |
| `no server is running` | `kovan-app serve` kapanmış. | Başka bir pencerede `kovan-app serve` başlatın, açık bırakın ve `kovan-app pair` komutunu yeniden çalıştırın. |
| `only a private IPv4 address` | `--host` ile verilen adrese bütün internet ulaşabilir. | Kendi ağınızdaki adresi yazın, örneğin `192.168.0.20`. |
| `is no address of this computer for the moment` | Bilgisayar o ağdan çıkmış ya da Tailscale kapalı. | Bir şey yapmayın. Adres geri gelince kendiliğinden açılır. Eşleşmiş telefonlar eşleşmiş kalır. Bilgisayarın adresi kalıcı olarak değiştiyse ve Tailscale yoksa bir kez daha eşleştirin. |
| `runs already with this state folder` | `serve` başka bir pencerede çalışıyor. | O pencereyi kullanın ya da orada Ctrl-C ile durdurun. |
| `names no computer that can be introduced` | `--machines` ile verilen dosyada hem `ssh` hem `input = true` satırı olan bir bilgisayar yok. | [Çalışan en küçük dosyaya bakın](start.md#i̇kinci-bilgisayar-kod-okutmadan), sonra sunucuyu yeniden başlatın. |
| ``start `kovan-app serve` first`` | `pair` için sunucu gerekir. | Başka bir pencerede `kovan-app serve -L kovan` başlatın. |
| `the pairing code expired` | 5 dakikadan çok geçmiş. | `kovan-app pair` komutunu yeniden çalıştırın. |
| QR kod sığmıyor | Pencere küçük. Program ne kadar büyük olması gerektiğini söyler. | Pencereyi büyütün ya da `kovan-app pair --png code.png` çalıştırıp resmi açın. Sonra resmi silin. |

## Telefonum kayboldu

| Yazın | Ne yapar |
| --- | --- |
| `kovan-app devices` | telefonlarınızı kimlikleriyle gösterir |
| `kovan-app revoke DEVICE_ID` | bu telefonun erişimi hemen kesilir |

Bunu telefonla eşleştirdiğiniz her bilgisayarda yapın: her biri telefonun erişimine kendisi karar verir.

Ajanlarınız çalışmayı sürdürür.

## Hiçbiri uymuyor

Gördüğünüz iletiyi, iOS sürümünüzü ve `kovan --version` çıktısını yazıp [bir kayıt açın](https://github.com/umitkacar/kovan-z-app/issues). Adresleri, kodları ve özel bilgileri yazmayın.
