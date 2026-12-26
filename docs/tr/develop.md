# Uygulamayı kendiniz derleyin ve değiştirin

[English](../develop.md)

| Klasör | Ne var? |
|---|---|
| `server/` | `kovan-app serve` ve `kovan-app pair`: KOVAN'ın çalıştığı bilgisayardaki küçük HTTPS sunucusu. Python 3.11 ya da sonrası yeter, kurulacak paket yoktur. KOVAN'ı ve terminal çekirdeğini sabit komutlarla çalıştırır, yanıtları eşleşmiş telefonlara verir. |
| `ios/KovanApp/` | SwiftUI uygulaması. Xcode ile eşlenen bir klasördür: buraya eklenen dosyalar, projeyi düzenlemeden derlenir. |
| `ios/KovanKit/` | Veri, eşleştirme ve kurallar; ekran içermez. Testleri Mac'te çalışır. |
| `ios/KovanTerminal/` | Canlı terminal. [Kendi sayfası (İngilizce)](../../ios/KovanTerminal/README.md) |
| `android/` | Android uygulaması. Yapılıyor, henüz bir paketi yok. [Kendi sayfası (İngilizce)](../../android/README.md) |
| `tests/` | Sunucunun gerçek bir KOVAN ile, metinlerin iki dilde ve bu sayfaların testleri. |

## Uygulamayı telefona yükleyin

Xcode kurulu bir Mac, kabloyla bağlı bir iPhone (eşleştirilmiş, Geliştirici Modu açık) ve Apple ekip kimliğiniz gerekir (10 karakter; Xcode > Settings > Accounts).

```sh
KOVAN_IOS_TEAM="ABCDE12345" scripts/install-ios.sh --launch
```

Betik uygulamayı derler, Apple Development kimliğinizle imzalar ve telefona yükler. Birden çok telefon bağlıysa `--device` ile `xcrun devicectl list devices` çıktısındaki UDID'yi ekleyin. Depoda hazır bir ekip kimliği yoktur.

Android paketi yapmak için: [Make a package for Android](../develop.md#make-a-package-for-android) (İngilizce).

## Test edin

```sh
(cd ios/KovanKit && swift test)
(cd android && ./gradlew testDebugUnitTest lintDebug)
KOVAN_BIN=/absolute/path/to/kovan python3 -m unittest discover -s tests -t .
```

KOVAN ya da Xcode isteyen testler, onlar yoksa adlarıyla atlanır.

## Değiştirin

- Proje ayarları `ios/project.yml` dosyasındadır. Değiştirdikten sonra `xcodegen generate --spec ios/project.yml` çalıştırın ve projeyi de commit edin.
- Oradaki 0.2.0 (2) sürümü yalnızca yer tutar; kendi derlemeniz bunu gösterir. Bir sürüm numarasını derlenirken alır: `xcodebuild … MARKETING_VERSION=0.5.2 CURRENT_PROJECT_VERSION=47`.
- Yeni bir metnin `ios/KovanApp/Localizable.xcstrings` içinde İngilizcesi ve Türkçesi olmalıdır; yoksa bir test düşer.
- İnsana gösterilen yeni bir ileti, iki dilde de [sorun giderme](troubleshooting.md) sayfasına yazılır.
