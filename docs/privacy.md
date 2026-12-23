# Privacy

[Türkçe](#gizlilik)

Hive-Z, the phone app for KOVAN, talks to your own computer and to nobody else. There is no account, no advertising, no tracking and no analytics. We, the makers, receive nothing from the app.

**What goes to your computer.** When you pair, the phone sends its name, so that you can recognise it. After that it asks your computer for your sessions, terminals and talks with the agents. If you allowed this phone to type, it sends what you type to them. The connection is encrypted, and the phone accepts only the certificate it saw when you paired.

**What stays on the phone.** The pairing is in the phone's Keychain; it is not copied to iCloud or to another device. A phone that may type has its own key in the Secure Enclave, the part of the phone that never gives a key out. The app also remembers what you chose in it, such as layout, look, sounds and language. It keeps the message you are still writing, with the names of the files beside it but not the files, and the place up to which you have read, so that all of it is there after a restart; these are readable only while the phone is unlocked and are not in backups. What your agents wrote and the terminal text are shown and not saved. When you search in them, older lines come to the phone too; they stay in its memory and are gone when you close the page. What you look for never leaves the phone. When you have an answer read aloud, a voice of the phone itself reads it, on the phone.

**What stays on your computer.** The name of each paired phone, when it was paired and last seen, and what is needed to recognise it: a fingerprint of its access word, or the public half of its key. Neither opens anything by itself. For the last 500 messages and the last 500 answers of each phone it also keeps the number, the time, what became of it, and a fingerprint, so that nothing is given twice; not the words. Your agents keep their own records there, as always.

**Tasks.** A task is a text that you wrote, so your computer has to keep it: the last 200 tasks with their texts, the folder, and up to 2,000 letters of the answer. They are in a file that only your user account can read, and so also in the backups of your computer. Every phone that is paired with this computer sees them. You can delete a finished task in the app; what the agent did stays.

**Photos and files.** Only what you choose is sent, and only from a phone that may type. It goes to your computer as soon as you choose it, before you send the words. The app cannot look through your photo library. A photo is written anew on the phone before it goes, without the place, the time and the camera. A PDF or a text goes as it is: a PDF can hold its author and other details that its maker left inside. On your computer they stand in a folder that only your user account can read, never in a project, and so they are also in the backups of your computer, where they can stay longer. They go seven days after their last use, sooner when all of them together need more than 200 MB, when you take them away in the app, or when the phone is cut off. If `kovan-app` is not running on that day, they go as soon as it runs again. Of a file that is gone, a fingerprint and a time stay, without its name, until the phone is cut off. The agent reads what you send: what is in it reaches the service she works with, and her own record on your computer may keep it longer.

**The camera** is used only to scan the pairing code. No picture of it is saved or sent.

**Deleting.** Settings, then Unpair, removes the pairing and these notes from the phone. `kovan-app revoke` on the computer cuts a phone off and removes what is kept about this phone. The tasks belong to the computer and stay until you delete them.

**Apple.** If you share crash data with app developers in your iPhone's settings, Apple passes us crash reports.

**Your agents** run on your computer. What they send to their own services is a matter between you and those services.

If the app learns to do something that changes this page, the page changes in the same version. Questions: [open an issue](https://github.com/umitkacar/kovan-z-app/issues), without private details.

Last changed: 23 December 2026.

---

# Gizlilik

KOVAN'ın telefon uygulaması Kovan-Z yalnızca kendi bilgisayarınızla konuşur. Hesap, reklam, izleme ve kullanım ölçümü yoktur. Uygulamayı yapanlara, yani bize, uygulamadan hiçbir şey gelmez.

**Bilgisayarınıza gidenler.** Eşleştirme sırasında telefon, onu tanıyabilmeniz için adını gönderir. Sonra bilgisayarınızdan oturumlarınızı, terminallerinizi ve ajanlarla konuşmalarınızı ister. Bu telefona yazma izni verdiyseniz, yazdıklarınızı ajanlara gönderir. Bağlantı şifrelidir; telefon yalnızca eşleştirme sırasında gördüğü sertifikayı kabul eder.

**Telefonda kalanlar.** Eşleştirme bilgisi telefonun Anahtar Zinciri'nde durur; iCloud'a ya da başka bir cihaza kopyalanmaz. Yazma izni olan telefonun kendi anahtarı Secure Enclave'dedir; telefonun bu bölümü anahtarı hiç dışarı vermez. Uygulama içinde seçtiklerinizi de hatırlar: düzen, görünüm, sesler ve dil gibi. Henüz göndermediğiniz mesajı, yanındaki dosyaların adlarını (dosyaların kendisini değil) ve okuduğunuz yeri de saklar; uygulama yeniden açıldığında hepsi yerindedir. Bunlar yalnızca telefonun kilidi açıkken okunabilir ve yedeklere girmez. Ajanlarınızın yazdıkları ve terminal metni gösterilir, kaydedilmez. Bunların içinde arama yaptığınızda daha eski satırlar da telefona gelir; yalnızca bellekte durur, sayfayı kapattığınızda silinir. Aradığınız sözcük telefondan hiç çıkmaz. Bir yanıtı sesli dinlediğinizde onu telefonun kendi sesi, telefonda okur.

**Bilgisayarınızda kalanlar.** Eşleşen her telefonun adı, eşleştirme ve son görülme zamanı ile onu tanımaya yarayan bilgi: erişim sözcüğünün parmak izi ya da anahtarının açık yarısı. İkisi de tek başına hiçbir şeyi açmaz. Hiçbir şey iki kez gitmesin diye, her telefonun son 500 mesajının ve son 500 yanıtının numarası, saati, sonucu ve parmak izi de durur; sözleri durmaz. Ajanlarınız kendi kayıtlarını her zamanki gibi orada tutar.

**İşler.** İş, sizin yazdığınız bir metindir; bu yüzden bilgisayarınız onu saklamak zorundadır: son 200 işin metni, klasörü ve yanıtın en çok 2.000 harfi durur. Bunlar yalnızca sizin kullanıcı hesabınızın okuyabildiği bir dosyadadır; bilgisayarınızın yedeklerine de girer. Bu bilgisayarla eşleşen her telefon onları görür. Biten bir işi uygulamadan silebilirsiniz; ajanın yaptığı iş kalır.

**Fotoğraflar ve dosyalar.** Yalnızca seçtikleriniz gönderilir, o da yalnızca yazma izni olan telefondan. Dosya, siz mesajı göndermeden önce, seçtiğiniz anda bilgisayarınıza gider. Uygulama fotoğraf arşivinizi göremez. Fotoğraf gitmeden önce telefonda yeniden yazılır; çekildiği yer, zaman ve kamera bilgisi kalmaz. PDF ya da metin olduğu gibi gider; bir PDF'nin içinde yazarının adı ve hazırlayanın bıraktığı başka bilgiler olabilir. Bilgisayarınızda yalnızca sizin kullanıcı hesabınızın okuyabildiği bir klasörde dururlar, hiçbir zaman bir projenin içinde değil. Bilgisayarınızın yedeklerine de girerler ve orada daha uzun kalabilirler. Son kullanımdan yedi gün sonra silinirler; hepsi birlikte 200 MB'ı aşarsa, siz uygulamadan kaldırırsanız ya da telefonun erişimi kesilirse daha önce. O gün `kovan-app` çalışmıyorsa, yeniden çalıştığı anda silinirler. Silinen dosyanın adı kalmaz; parmak izi ve zamanı, telefonun erişimi kesilene kadar durur. Gönderdiğinizi ajan okur: içindekiler ajanın kullandığı hizmete ulaşır, ajanın bilgisayarınızdaki kendi kaydında da daha uzun kalabilir.

**Kamera** yalnızca eşleştirme kodunu okumak için kullanılır. Kameranın görüntüsü kaydedilmez ya da gönderilmez.

**Silme.** Ayarlar'daki "Bu telefonun eşleştirmesini kaldır" düğmesi eşleştirmeyi ve bu notları telefondan siler. Bilgisayardaki `kovan-app revoke` komutu telefonun erişimini keser ve o telefon hakkında tutulanları siler. İşler bilgisayara aittir; siz silene kadar durur.

**Apple.** iPhone ayarlarında çökme verilerini uygulama geliştiricileriyle paylaşmayı seçtiyseniz, Apple çökme raporlarını bize iletir.

**Ajanlarınız** bilgisayarınızda çalışır. Onların kendi hizmetlerine gönderdikleri, sizinle o hizmetler arasındadır.

Uygulamaya bu sayfayı değiştiren bir özellik gelirse sayfa da aynı sürümde değişir. Sorularınız için özel bilgi yazmadan [bir kayıt açabilirsiniz](https://github.com/umitkacar/kovan-z-app/issues).

Son değişiklik: 23 Aralık 2026.
