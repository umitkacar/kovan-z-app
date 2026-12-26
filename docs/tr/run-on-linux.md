# Sunucuyu Linux'ta açık tutma

İlk kez mi buradasınız? [Başlangıç](start.md) sayfasından başlayın. Orada sunucu, açık kalan bir pencerede çalışır. Bu sayfa, telefona o pencere olmadan, yeniden başladıktan sonra da yanıt verecek bir bilgisayar içindir. Ubuntu 24.04'te denendi.

## Açın

Önce üç şey hazır olmalı: [Başlangıç](start.md) sayfasındaki gibi `kovan` ve `~/kovan-app`, bir de elle bir kez başlattığınız sunucu; böylece satırınızı bilirsiniz.

Bu komut size ait tek bir dosya yazar ve `sudo` istemez:

```sh
mkdir -p ~/.config/systemd/user
cat > ~/.config/systemd/user/kovan-app.service <<'END'
[Unit]
Description=The phone's server of Kovan-Z

[Service]
ExecStart=/bin/bash -lc 'exec python3 ~/kovan-app/server/kovan-app serve -L kovan --host lan'
Restart=on-failure
RestartSec=5
KillMode=process

[Install]
WantedBy=default.target
END
```

Sizin satırınız başka mı, örneğin Tailscale adresli mi? O zaman `exec` sözünden sonra kendinizinkini yazın. Penceredeki sunucuyu Ctrl-C ile durdurun, çünkü aynı anda yalnızca biri çalışır; sonra:

```sh
systemctl --user enable --now kovan-app
```

Artık oturumunuz açık olduğu sürece çalışır. Kimse oturum açmamışken de çalışsın mı, örneğin ekranı olmayan bir bilgisayarda? O zaman bir kez:

```sh
loginctl enable-linger
```

Böyle yazıldığında sunucu, bir ajandan hiçbir şey almadan başlar. Yine de bir ajan `serve`'ü elle başlattıysa sunucu, o ajanın oturumuna ait olduğunu bildiği ayarları unutur; benzeyen ama tanımadığı bir ayar kalır ve açılırken adını yazar.

`KillMode=process` satırına dokunmayın. Telefondan başlattığınız bir ajan bu sunucunun altında çalışıyor olabilir; o satır olmazsa sunucuyla birlikte kapanır.

## Göz kulak olun

| İş | Komut |
| --- | --- |
| Çalışıyor mu? | `systemctl --user status kovan-app` |
| Ne yazdı? | `journalctl --user -u kovan-app -n 20` |
| Güncellemeden ya da dosyayı değiştirdikten sonra yeniden başlatma | `systemctl --user daemon-reload`, ardından `systemctl --user restart kovan-app` |
| Telefon eşleştirme | [Başlangıç](start.md#3-kodu-gösterin) sayfasındaki gibi, büyük bir pencerede `kovan-app pair` |
| Bilgisayar yeniden başlayana kadar durdurma | `systemctl --user stop kovan-app` |

Eşleşen telefonlar eşleşmiş kalır. Bilgisayar yeniden başlayınca kovan boştur: ilk ajanı telefondan başlatın ya da bilgisayarda `kovan start` yazın.

## Telefon onu bulamıyorsa

- **Ubuntu'nun güvenlik duvarı** açıksa hiçbir telefonu içeri almaz: [tek satır](troubleshooting.md#bilgisayarda).
- **Bilgisayar uyuyordur.** Masaüstünde Ayarlar, Güç bölümünden Otomatik Askıya Alma'yı kapatın.
- **Adresi değişmiştir.** Yönlendirici bilgisayara yeni bir adres verebilir. Sunucu kendiliğinden uyum sağlar; telefon yeni adresi Tailscale üzerinden öğrenir ya da bir kez daha eşleştirirsiniz.

## Bilgisayarı buluyor ama ajan başlamıyorsa

Uygulamadaki bağlantı kontrolü Claude Code'un bulunamadığını söyler. Bir hizmet `~/.bashrc` dosyasını okumaz; Node'unkiler gibi bazı kurulumlar ise `claude` klasörünü yalnızca oraya yazar. `claude` komutunun çalıştığı bir terminalde:

```sh
c=$(type -P claude) && echo "export PATH=\"$(dirname "$c"):\$PATH\"" >> ~/.profile
systemctl --user restart kovan-app
```

`~/.bash_profile` dosyanız mı var? O zaman `~/.profile` yerine onu yazın.

## Kaldırmak isterseniz

```sh
systemctl --user disable --now kovan-app
loginctl disable-linger
```

Sonra `~/.config/systemd/user/kovan-app.service` dosyasını silin. İkinci satır yalnızca onu siz açtıysanız ve başka bir şeyiniz ona gerek duymuyorsa gerekir. Gerisi [Başlangıç](start.md#kaldırmak-isterseniz) sayfasında.
