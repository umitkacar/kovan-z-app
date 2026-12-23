# Privacy

[Türkçe](#gizlilik)

Hive-Z, the phone app for KOVAN, talks to your own computer and to nobody else. There is no account, no advertising, no tracking and no analytics. We, the makers, receive nothing from the app.

**What goes to your computer.** When you pair, the phone sends its name, so that you can recognise it. After that it asks your computer for your sessions, terminals and talks with the agents. If you allowed this phone to type, it sends what you type to them. The connection is encrypted, and the phone accepts only the certificate it saw when you paired.

**What stays on the phone.** The pairing is in the phone's Keychain; it is not copied to iCloud or to another device. A phone that may type has its own key in the Secure Enclave, the part of the phone that never gives a key out. The app also remembers what you chose in it, such as layout, look, sounds and language. It keeps the message you are still writing and the place up to which you have read, so that both are there after a restart; these are readable only while the phone is unlocked and are not in backups. What your agents wrote and the terminal text are shown and not saved.

**What stays on your computer.** The name of each paired phone, when it was paired and last seen, and what is needed to recognise it: a fingerprint of its access word, or the public half of its key. Neither opens anything by itself. For the last 500 messages and the last 500 answers of each phone it also keeps the number, the time, what became of it, and a fingerprint, so that nothing is given twice; not the words. Your agents keep their own records there, as always.

**The camera** is used only to scan the pairing code. No picture is saved or sent.

**Deleting.** Settings, then Unpair, removes the pairing and these notes from the phone. `kovan-app revoke` on the computer cuts a phone off and removes all of this.

**Apple.** If you share crash data with app developers in your iPhone's settings, Apple passes us crash reports.

**Your agents** run on your computer. What they send to their own services is a matter between you and those services.

If the app learns to do something that changes this page, the page changes in the same version. Questions: [open an issue](https://github.com/umitkacar/kovan-app/issues), without private details.

Last changed: 23 December 2026.

---

# Gizlilik

KOVAN'ın telefon uygulaması Kovan-Z yalnızca kendi bilgisayarınızla konuşur. Hesap, reklam, izleme ve kullanım ölçümü yoktur. Uygulamayı yapanlara, yani bize, uygulamadan hiçbir şey gelmez.

**Bilgisayarınıza gidenler.** Eşleştirme sırasında telefon, onu tanıyabilmeniz için adını gönderir. Sonra bilgisayarınızdan oturumlarınızı, terminallerinizi ve ajanlarla konuşmalarınızı ister. Bu telefona yazma izni verdiyseniz, yazdıklarınızı ajanlara gönderir. Bağlantı şifrelidir; telefon yalnızca eşleştirme sırasında gördüğü sertifikayı kabul eder.

**Telefonda kalanlar.** Eşleştirme bilgisi telefonun Anahtar Zinciri'nde durur; iCloud'a ya da başka bir cihaza kopyalanmaz. Yazma izni olan telefonun kendi anahtarı Secure Enclave'dedir; telefonun bu bölümü anahtarı hiç dışarı vermez. Uygulama içinde seçtiklerinizi de hatırlar: düzen, görünüm, sesler ve dil gibi. Henüz göndermediğiniz mesajı ve okuduğunuz yeri de saklar; uygulama yeniden açıldığında ikisi de yerindedir. Bunlar yalnızca telefonun kilidi açıkken okunabilir ve yedeklere girmez. Ajanlarınızın yazdıkları ve terminal metni gösterilir, kaydedilmez.

**Bilgisayarınızda kalanlar.** Eşleşen her telefonun adı, eşleştirme ve son görülme zamanı ile onu tanımaya yarayan bilgi: erişim sözcüğünün parmak izi ya da anahtarının açık yarısı. İkisi de tek başına hiçbir şeyi açmaz. Hiçbir şey iki kez gitmesin diye, her telefonun son 500 mesajının ve son 500 yanıtının numarası, saati, sonucu ve parmak izi de durur; sözleri durmaz. Ajanlarınız kendi kayıtlarını her zamanki gibi orada tutar.

**Kamera** yalnızca eşleştirme kodunu okumak için kullanılır. Hiçbir görüntü kaydedilmez ya da gönderilmez.

**Silme.** Ayarlar'daki "Bu telefonun eşleştirmesini kaldır" düğmesi eşleştirmeyi ve bu notları telefondan siler. Bilgisayardaki `kovan-app revoke` komutu telefonun erişimini keser ve bunların hepsini siler.

**Apple.** iPhone ayarlarında çökme verilerini uygulama geliştiricileriyle paylaşmayı seçtiyseniz, Apple çökme raporlarını bize iletir.

**Ajanlarınız** bilgisayarınızda çalışır. Onların kendi hizmetlerine gönderdikleri, sizinle o hizmetler arasındadır.

Uygulamaya bu sayfayı değiştiren bir özellik gelirse sayfa da aynı sürümde değişir. Sorularınız için özel bilgi yazmadan [bir kayıt açabilirsiniz](https://github.com/umitkacar/kovan-app/issues).

Son değişiklik: 23 Aralık 2026.
