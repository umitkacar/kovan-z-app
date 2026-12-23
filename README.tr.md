# Kovan-Z

**Ajanlarınız tek kovanda, cebinizde.** Kovan-Z, [KOVAN](https://github.com/umitkacar/KOVAN)'ın telefon uygulamasıdır. İngilizcede adı Hive-Z'dir.

[English](README.md) · [On dakikada başlayın](docs/tr/start.md) · [Bir şey çalışmıyor](docs/tr/troubleshooting.md)

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/ui/opening-tr-dark.gif">
    <img src="docs/ui/opening-tr-light.gif" width="270" alt="Uygulama açılıyor: işçi arılar kovana girip çıkıyor, kraliçe yükseliyor, kamera kapıdan içeri uçuyor">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/ui/hive-tr-dark.png">
    <img src="docs/ui/hive-tr-light.png" width="270" alt="Kovan ekranı: kraliçe bir ajanın beklediğini söylüyor, petekte her ajan için bir işçi arı var">
  </picture>
</p>

Claude Code, Codex ve öteki ajanlarınız bilgisayarınızda çalışıyor. Siz mutfaktasınız. Hangisi sizi bekliyor?

**Kraliçeye bir bakış yeter.** Bekleyen yoksa sakindir, biri bekliyorsa çağırır, bilgisayara ulaşılamıyorsa uyur. Her işçi arı bir ajanınızdır: çalışırken uçar, işi bitince balla döner.

**Bir arıya dokunun, terminaline bakın.** Gerçek terminal, canlı ve kendi renkleriyle. Siz bakarken bilgisayarınızda hiçbir şey kıpırdamaz. Oradan yazabilirsiniz de.

**Tek dokunuşla yanıtlayın.** Claude Code izin istediğinde komutun tamamını görür, İzin ver ya da Reddet düğmesine dokunursunuz. Yanıt yalnız o soruya gider. Bunun için Claude Code'a [bir ayar](docs/tr/start.md) eklersiniz.

<p align="center">
  <img src="docs/ui/hive-tr.png" width="200" alt="Kovan: bir ajan sizi bekliyor, sorusu İzin ver ve Reddet düğmeleriyle duruyor">
  <img src="docs/ui/answer-tr.png" width="200" alt="Bir ajanla konuşma: son sözleri ve komutun tamamıyla sorusu">
  <img src="docs/ui/terminal-tr.png" width="200" alt="Bir ajanın canlı terminali, ekranda bir soru">
  <img src="docs/ui/pair-tr.png" width="200" alt="Eşleştirme: bilgisayarla karşılaştırılacak altı rakam">
</p>

<p align="center"><sub>Resimler örnek kovandan.</sub></p>

## Başlayın

1. Mac ya da Linux bilgisayarınızda [KOVAN](https://github.com/umitkacar/KOVAN)'ı ve ajanlarınızı çalıştırın.
2. Orada küçük sunucuyu başlatın: `kovan-app serve -L kovan`
3. Kodu gösterin: `kovan-app pair`
4. iPhone ile okutun ve altı rakamı karşılaştırın.

[Bütün adımlar, kopyalanacak komutlarla](docs/tr/start.md)

## Yalnız sizin

- **Arada kimse yok.** Telefon, Wi-Fi ya da Tailscale üzerinden kendi bilgisayarınızla konuşur. Hesap yok, bize ait bir sunucu yok, izleme yok. [Gizlilik](docs/privacy.md#gizlilik)
- **Siz onaylamadan kimse eşleşemez.** Kod bir kez ve beş dakika geçerlidir. Bir telefon okuyup yazmadan önce bilgisayar size sorar.
- **Telefonunuz mu kayboldu?** Tek komut erişimini keser.

## Bilmeniz iyi olur

- Erken sürüm. Uygulama henüz App Store'da değil; Xcode ile [telefonunuza yüklersiniz](docs/develop.md#put-the-app-on-a-phone).
- Türkçe ve İngilizce. iOS 17 ya da sonrasını kullanan iPhone.

## Devamı

- [Başlangıç](docs/tr/start.md) · [Sorun giderme](docs/tr/troubleshooting.md) · [Gizlilik](docs/privacy.md#gizlilik)
- İngilizce: [sunucuyu açık tutmak](docs/run-on-mac.md) · [eşleştirme nasıl çalışır](docs/pairing.md) · [geliştiriciler için](docs/develop.md)

Lisans: KOVAN gibi Apache-2.0.
