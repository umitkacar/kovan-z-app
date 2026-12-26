# Sunucuyu Mac'te açık tutma

İlk kez mi buradasınız? [Başlangıç](start.md) sayfasından başlayın. Bu sayfada her günün ayrıntıları var.

Telefon kullanılırken Mac'te `kovan-app serve` çalışmalıdır. Bu sayfa komutları verir. Buradaki hiçbir şey açılış öğesi ya da arka plan hizmeti kurmaz: onu, açık tuttuğunuz bir terminal penceresinde siz başlatırsınız.

## Bir kez

- KOVAN kurulu olmalı ve bir oturum çalışmalı; örneğin `kovan start --detach main`. `-L` ya da `-S` yoksa `kovan start`, oturumu KOVAN'ın `kovan` adlı kendi sunucusunda açar; orada bakın: `kovan -L kovan -t main list` JSON yazmalı. (tmux dışında yalın `kovan list` başka bir sunucuya sorar ve hata verebilir.)
- OpenSSL ile derlenmiş Python 3.11 ya da sonrası; örneğin Homebrew'un `/opt/homebrew/bin/python3` programı. macOS'un `/usr/bin/python3` programını (3.9, LibreSSL) komut reddeder.
- Mac'te ve telefonda aynı ağa giriş yapmış Tailscale. `serve`, siz söylemezseniz Mac'in Tailscale adresinde dinler; `--host <yerel ağ adresi>` seçeneğini yalnızca güvendiğiniz bir ağda kullanın.
- Tailscale ağınızda erişim kuralları (ACL ya da grant) varsa, telefonun Mac'e `serve` kapısından ulaşmasına izin vermeleri gerekir (`--port` vermediyseniz 8765). Yoksa telefon zaman aşımına uğrar, Mac ise hiçbir şey görmez. Kapıya izin verin ya da telefon aynı Wi-Fi'dayken `serve --host <yerel ağ adresi>` kullanın.
- Bu deponun küçük sunucusu ve `kovan-app` komutu, [Başlangıç](start.md#1-küçük-sunucuyu-indirin) sayfasındaki gibi kurulmuş olmalı.
- Yerel ağ adresi değişebilir: yönlendirici, yeniden başlatma ya da Wi-Fi'a yeniden bağlanma sonrası Mac'e yenisini verebilir (DHCP). Telefon yenisini yalnızca Mac'ten, hâlâ çalışan bir adres üzerinden öğrenir. Bu yüzden Tailscale adresini de yazın (`--host lan --host <Tailscale adresi>`): o değişmez. Yalnızca yerel ağ adresi kullanıyorsanız yönlendiricide Mac'e sabit adres ayırın ya da adres değişince yeniden eşleştirin.

## Başlatın

Sunucu için bir terminal penceresi açın ve açık bırakın:

```sh
caffeinate -is kovan-app serve -L kovan
```

- `caffeinate -is`, sunucu çalışırken Mac'in uyumasını önler (uyuyan bir Mac telefona yanıt veremez). Pencereyi kapatmak ya da Ctrl-C ikisini de durdurur.
- Bunu bir ajana değil, kendi terminalinizden başlatın. Yine de bir ajan başlattıysa `serve`, o ajanın oturumuna ait olduğunu bildiği ayarları unutur; böylece telefondan başlatılan ajanlara geçmezler. Benzeyen ama tanımadığı bir ayar kalır ve `serve` açılırken adını yazar. Kendi ayarlarınız ve oturum açma bilginiz kalır.
- `-L kovan`, yukarıda `kovan start` komutunun kullandığı sunucudur. Telefon tam olarak `serve`'in adını verdiği sunucuyu görür: oturumlarınızı listeleyen `kovan` komutlarındaki `-L AD` ya da `-S /tam/yol/soket` değerinin aynısını kullanın. İkisi de yoksa `serve` tmux'un varsayılan sunucusunu okur; telefon eşleşir ama oturum göstermez.
- Eşleştirmeden önce bu sunucunun beklediğiniz oturumları listelediğine bakın: `kovan -L kovan inbox --all --json`.
- `kovan`, `PATH` içinde değilse `--kovan /tam/yol/kovan` ekleyin.
- Mac'e hem evden hem dışarıdan ulaşmak için iki adresi de yazın: `--host lan --host <Tailscale adresi>`. İkincisini `tailscale ip -4` gösterir.
- `serve` adreslerine 3 saniyede bir bakar ve onlar yüzünden asla durmaz. Yönlendirici Mac'e başka bir adres verirse ona uyar; Tailscale adresine de ulaşabilen bir telefon yenisini oradan öğrenir. Yabancı bir ağda kendiliğinden kapı açmaz ve bunu söyler. Mac'te yazdığınız adreslerin hiçbiri yoksa başlamayı reddeder.
- Bir durum klasöründe yalnızca bir `serve` çalışır; ikincisi reddedilir.
- Bilgisayarın adı eşleştirme koduna sığmayacak kadar uzunsa (Türkçe bir harf orada altı bayta kadar yer tutar) `serve` onu bir harfin bittiği yerden kısaltır ve bunu söyler.
- İlk satır adresi ve sertifikanın SHA-256 parmak izini yazar.
- Sertifika ve eşleşen telefonlar, `XDG_STATE_HOME` ayarlıysa `$XDG_STATE_HOME/kovan-app/`, değilse `~/.local/state/kovan-app/` klasöründe (0700) durur; yeniden başlatmak eşleşmeleri bozmaz. Her pencere aynı klasörü görmelidir: `XDG_STATE_HOME` pencereler arasında farklıysa her komuta, alt komuttan önce, aynı `--state-dir KLASÖR` seçeneğini verin (`kovan-app --state-dir KLASÖR serve -L kovan`).

## Telefonu eşleştirin

İkinci bir terminal penceresinde:

```sh
kovan-app pair
```

QR kod büyük bir pencere ister. Sığmazsa program ne kadar büyük olması gerektiğini söyler: pencereyi büyütün ya da `pair --png DOSYA` ile resme yazdırıp açın; resmi kimseye vermeyin ve eşleştirmeden sonra silin.

`pair`, sunucunun yanıt verip vermediğini denetlemez. Başlattığınız pencere açık kalsın; sunucu durduysa önce onu yeniden başlatın, sonra yeni bir kod için `pair` komutunu yeniden çalıştırın.

QR kodu Kovan-Z ile okutun. Telefon isteyince pencere telefonun adını ve 6 rakamı gösterir: yalnızca telefonda aynı rakamlar varsa `y` yazın. Kod 5 dakika ve tek telefon için geçerlidir. O pencerede Ctrl-C, telefon okutmuş olsun olmasın, kodu hemen kapatır. Pencerenin son satırında bu kodla eşleşen telefonun kimliği yazar (`revoke` bu kimliği ister).

## Göz kulak olun

| İş | Komut |
| --- | --- |
| Eşleşen telefonları listeleme | `kovan-app devices` |
| Bir telefonun eşleştirmesini kaldırma (sonraki isteği reddedilir) | `kovan-app revoke DEVICE_ID` |
| Claude Code için telefonda İzin ver ve Reddet | `kovan-app hook --print claude` bir ayar yazar; onu `~/.claude/settings.json` dosyasına, oradakilerin yanına siz ekleyin ve yeni bir oturum başlatın |
| Mac yeniden başladıktan sonra | KOVAN oturumunu başlatın, sonra yukarıdaki komutu yeniden çalıştırın; telefonlar eşleşmiş kalır |
| Telefon eşleşti ama oturum göstermiyor | `serve`, oturumlarınızdan başka bir sunucuyu okuyor: durdurun ve onları listeleyen `-L`/`-S` ile başlatın |
| Telefon sunucuya ulaşılamadığını söylüyor | Pencere hâlâ açık mı, Mac uyanık mı, Tailscale iki yanda da açık mı? Ağınızın kuralları telefona `serve` kapısını açıyor mu? Başka bir bilgisayardan `curl -k https://ADRES:8765/v1/health`, sunucu o adresten gerçekten ulaşılabiliyorsa `401` yanıtını verir; zaman aşımı ulaşılamadığını gösterir. |
| `serve`, "is no address of this computer for the moment" diyor | Mac o ağdan ayrıldı ya da Tailscale kapalı. Adres geri gelince kapı kendiliğinden açılır; öteki adres çalışmayı sürdürür |
| `serve`, "another network gives this computer" diye bir adres yazıyor | Yabancı bir ağdasınız ve kapı orada bilerek kapalı. O ağda da telefonlara yanıt vermek için `serve`'i yeniden başlatın |
| Telefon sertifikanın değiştiğini söylüyor | Durum klasörü değişti: telefonu yeniden eşleştirin |

## İsterseniz: oturum açılınca başlasın

Sunucuyu oturum açılışında bir LaunchAgent ile başlatmak mümkündür, ama bu Mac'te kalıcı bir değişikliktir: bilerek karar verin. LaunchAgent yukarıdaki komutun aynısını çalıştırır (`/usr/bin/caffeinate -is /opt/homebrew/bin/python3 <klasör>/server/kovan-app serve -L kovan`; ortamı terminalinizinkinden farklı olduğu için açık bir `--state-dir` ile), `RunAtLoad` ve `KeepAlive` kullanır ve çıktısını bir kayıt dosyasına yazar. Eşleştirme yine de terminalin başında bir insan ister.
