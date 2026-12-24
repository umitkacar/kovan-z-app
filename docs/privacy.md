# Privacy

[Türkçe](#gizlilik)

Hive-Z, the phone app for KOVAN, talks to your own computer and to nobody else. There is no account, no advertising, no tracking and no analytics. We, the makers, receive nothing from the app.

This page speaks of the iPhone app. An Android app is being built; there is no package yet, and it will have its own part here before there is one.

**What goes to your computer.** When you pair, the phone sends its name, so that you can recognise it. After that it asks your computer for your sessions, terminals and talks with the agents. If you allowed this phone to type, it sends what you type to them. The connection is encrypted, and the phone accepts only the certificate it saw when you paired.

**What stays on the phone.** The pairing is in the phone's Keychain; it is not copied to iCloud or to another device. A phone that may type has its own key in the Secure Enclave, the part of the phone that never gives a key out. The app also remembers what you chose in it, such as layout, look, sounds and language. It keeps the message you are still writing, with the names of the files beside it but not the files, and the place up to which you have read, so that all of it is there after a restart; these are readable only while the phone is unlocked and are not in backups. What your agents wrote and the terminal text are shown and not saved. When you search in them, older lines come to the phone too; they stay in its memory and are gone when you close the page. What you look for never leaves the phone. When you have an answer read aloud, a voice of the phone itself reads it, on the phone.

**What stays on your computer.** The name of each paired phone, when it was paired and last seen, and what is needed to recognise it: a fingerprint of its access word, or the public half of its key. Neither opens anything by itself. For the last 500 messages and the last 500 answers of each phone it also keeps the number, the time, what became of it, and a fingerprint, so that nothing is given twice; not the words. Your agents keep their own records there, as always.

**Tasks.** A task is a text that you wrote, so your computer has to keep it: the last 200 tasks with their texts, the folder, and up to 2,000 letters of the answer. They are in a file that only your user account can read, and so also in the backups of your computer. Every phone that is paired with this computer sees them. You can delete a finished task in the app; what the agent did stays.

**Photos and files.** Only what you choose is sent, and only from a phone that may type. It goes to your computer as soon as you choose it, before you send the words. The app cannot look through your photo library. A photo is written anew on the phone before it goes, without the place, the time and the camera. A PDF or a text goes as it is: a PDF can hold its author and other details that its maker left inside. On your computer they stand in a folder that only your user account can read, never in a project, and so they are also in the backups of your computer, where they can stay longer. They go seven days after their last use, sooner when all of them together need more than 200 MB, when you take them away in the app, or when the phone is cut off. If `kovan-app` is not running on that day, they go as soon as it runs again. Of a file that is gone, a fingerprint and a time stay, without its name, until the phone is cut off. If it went with a task, its name stays in the task for as long as the task is kept. The agent reads what you send: what is in it reaches the service she works with, and her own record on your computer may keep it longer.

**Speaking.** You can speak a message in place of typing it. The microphone is on only after you tap it. It goes off when you tap again, after eight seconds without a word, and when you leave the page or the app. The phone itself turns your words into text: neither your voice nor the text goes to Apple or to us. Where the phone cannot do that by itself for your language, the app does not listen. The phone may fetch the language from Apple once. When iOS asks for your permission, its own text speaks of data that is sent to Apple: that is the general text for every app, and this app lets the words be understood on the phone only. The sound is not kept. The words stand in the field, and nothing goes to your agent until you send it.

**Files that an agent gives you.** An agent can give you a file, such as a PDF that it has made for you. Your computer keeps a copy of it for seven days, beside your photos and files, and every phone that is paired with this computer sees it. The phone loads it when you tap it and forgets it when you leave the page, unless you save it yourself. You can take it away in the app; the agent's own file stays.

**What has changed in a folder.** When you look at the changes in an agent's folder, the phone asks your computer for the names of the files and, for the one that you tap, its lines. They are shown and not saved, neither on the phone nor a second time on the computer. Files whose name says that they often hold a secret, such as `.env`, come without their lines.

**What happened.** So that you can see what your agents did while you were away, the computer keeps a short book: which agent began, ended a turn, asked something or was closed, and when. No word of a talk is in it, no question and no command. It holds the names of the agent and of her session; the session of an agent that you start from the phone is named after its folder. It goes back seven days, or 5,000 entries, in a file that only your user account can read. The phone keeps only the place up to which you have looked.

**A board of your own.** If you set up a board on your computer, the phone shows what stands in the two files that you name, only on the phones that you name, and keeps nothing of it.

**Alerts.** Alerts work today only where the computer is set up for them with the key of the app's publisher; on every other computer nothing is sent, and the app shows no switch. They are off until you switch them on. Then your own computer tells Apple that an agent waits, and Apple brings it to this phone; no server of ours takes part. Apple can read how many agents wait, when, whether the alert makes a sound, when it is over, which app and which phone it is for, and the network address of your computer. What it is about, the agent's name, the question and the command, is sealed: only your phone has the key beside your computer. The computer keeps the phone's address at Apple and this key until you switch alerts off or cut the phone off, or until it has heard nothing from the phone for 14 days.

**The camera** is used only to scan the pairing code. No picture of it is saved or sent.

**Deleting.** Settings, then Unpair, removes the pairing and these notes from the phone. `kovan-app revoke` on the computer cuts a phone off and removes what is kept about this phone. The tasks belong to the computer and stay until you delete them.

**Apple.** If you share crash data with app developers in your iPhone's settings, Apple passes us crash reports.

**Your agents** run on your computer. What they send to their own services is a matter between you and those services.

If the app learns to do something that changes this page, the page changes in the same version. Questions: [open an issue](https://github.com/umitkacar/kovan-z-app/issues), without private details. Responsible is Ümit Kaçar, İstanbul, Türkiye; the address for private questions about your own data, and for asking us to delete what you wrote to us, stands [on this page](https://umitkacar.github.io/kovan-z/gizlilik#en).

Last changed: 24 December 2026.

---

# Gizlilik

KOVAN'ın telefon uygulaması Kovan-Z yalnızca kendi bilgisayarınızla konuşur. Hesap, reklam, izleme ve kullanım ölçümü yoktur. Uygulamayı yapanlara, yani bize, uygulamadan hiçbir şey gelmez.

Bu sayfa iPhone uygulamasını anlatır. Android uygulaması yapılıyor; henüz bir kurulum paketi yok. Paket çıkmadan önce burada kendi bölümü olacak.

**Bilgisayarınıza gidenler.** Eşleştirme sırasında telefon, onu tanıyabilmeniz için adını gönderir. Sonra bilgisayarınızdan oturumlarınızı, terminallerinizi ve ajanlarla konuşmalarınızı ister. Bu telefona yazma izni verdiyseniz, yazdıklarınızı ajanlara gönderir. Bağlantı şifrelidir; telefon yalnızca eşleştirme sırasında gördüğü sertifikayı kabul eder.

**Telefonda kalanlar.** Eşleştirme bilgisi telefonun Anahtar Zinciri'nde durur; iCloud'a ya da başka bir cihaza kopyalanmaz. Yazma izni olan telefonun kendi anahtarı Secure Enclave'dedir; telefonun bu bölümü anahtarı hiç dışarı vermez. Uygulama içinde seçtiklerinizi de hatırlar: düzen, görünüm, sesler ve dil gibi. Henüz göndermediğiniz mesajı, yanındaki dosyaların adlarını (dosyaların kendisini değil) ve okuduğunuz yeri de saklar; uygulama yeniden açıldığında hepsi yerindedir. Bunlar yalnızca telefonun kilidi açıkken okunabilir ve yedeklere girmez. Ajanlarınızın yazdıkları ve terminal metni gösterilir, kaydedilmez. Bunların içinde arama yaptığınızda daha eski satırlar da telefona gelir; yalnızca bellekte durur, sayfayı kapattığınızda silinir. Aradığınız sözcük telefondan hiç çıkmaz. Bir yanıtı sesli dinlediğinizde onu telefonun kendi sesi, telefonda okur.

**Bilgisayarınızda kalanlar.** Eşleşen her telefonun adı, eşleştirme ve son görülme zamanı ile onu tanımaya yarayan bilgi: erişim sözcüğünün parmak izi ya da anahtarının açık yarısı. İkisi de tek başına hiçbir şeyi açmaz. Hiçbir şey iki kez gitmesin diye, her telefonun son 500 mesajının ve son 500 yanıtının numarası, saati, sonucu ve parmak izi de durur; sözleri durmaz. Ajanlarınız kendi kayıtlarını her zamanki gibi orada tutar.

**İşler.** İş, sizin yazdığınız bir metindir; bu yüzden bilgisayarınız onu saklamak zorundadır: son 200 işin metni, klasörü ve yanıtın en çok 2.000 harfi durur. Bunlar yalnızca sizin kullanıcı hesabınızın okuyabildiği bir dosyadadır; bilgisayarınızın yedeklerine de girer. Bu bilgisayarla eşleşen her telefon onları görür. Biten bir işi uygulamadan silebilirsiniz; ajanın yaptığı iş kalır.

**Fotoğraflar ve dosyalar.** Yalnızca seçtikleriniz gönderilir, o da yalnızca yazma izni olan telefondan. Dosya, siz mesajı göndermeden önce, seçtiğiniz anda bilgisayarınıza gider. Uygulama fotoğraf arşivinizi göremez. Fotoğraf gitmeden önce telefonda yeniden yazılır; çekildiği yer, zaman ve kamera bilgisi kalmaz. PDF ya da metin olduğu gibi gider; bir PDF'nin içinde yazarının adı ve hazırlayanın bıraktığı başka bilgiler olabilir. Bilgisayarınızda yalnızca sizin kullanıcı hesabınızın okuyabildiği bir klasörde dururlar, hiçbir zaman bir projenin içinde değil. Bilgisayarınızın yedeklerine de girerler ve orada daha uzun kalabilirler. Son kullanımdan yedi gün sonra silinirler; hepsi birlikte 200 MB'ı aşarsa, siz uygulamadan kaldırırsanız ya da telefonun erişimi kesilirse daha önce. O gün `kovan-app` çalışmıyorsa, yeniden çalıştığı anda silinirler. Silinen dosyanın parmak izi ve zamanı, adı olmadan, telefonun erişimi kesilene kadar durur. Dosya bir işle birlikte gittiyse adı, o iş saklandığı sürece işin kaydında kalır. Gönderdiğinizi ajan okur: içindekiler ajanın kullandığı hizmete ulaşır, ajanın bilgisayarınızdaki kendi kaydında da daha uzun kalabilir.

**Sesle yazma.** Mesajınızı yazmak yerine söyleyebilirsiniz. Mikrofon yalnızca siz dokununca açılır. Yeniden dokunduğunuzda, sekiz saniye hiçbir söz duymadığında ve sayfadan ya da uygulamadan çıktığınızda kapanır. Sözlerinizi yazıya telefonun kendisi çevirir: ne sesiniz ne de yazı Apple'a ya da bize gider. Telefon bunu sizin dilinizde kendi başına yapamıyorsa uygulama dinlemez. Telefon bu dili Apple'dan bir kez indirebilir. iOS izin isterken kendi metninde Apple'a gönderilen verilerden söz eder: bu, bütün uygulamalar için aynı olan genel metindir; bu uygulama sözleri yalnızca telefonda çevirtir. Ses saklanmaz. Sözler yazı alanında durur; siz göndermeden ajanınıza hiçbir şey gitmez.

**Ajanın size verdiği dosyalar.** Ajan size bir dosya verebilir; örneğin sizin için hazırladığı bir PDF. Bilgisayarınız onun bir kopyasını, fotoğraf ve dosyalarınızın yanında yedi gün saklar; bu bilgisayarla eşleşen her telefon onu görür. Telefon dosyayı siz dokununca yükler ve kendiniz kaydetmediyseniz sayfadan çıkınca unutur. Dosyayı uygulamadan kaldırabilirsiniz; ajanın kendi dosyası kalır.

**Bir klasörde değişenler.** Ajanın klasöründeki değişikliklere baktığınızda telefon, bilgisayarınızdan dosyaların adlarını, dokunduğunuz dosyanın da satırlarını ister. Bunlar gösterilir, kaydedilmez: ne telefonda kalır ne de bilgisayarda ikinci bir kopyası tutulur. `.env` gibi, adından çoğu zaman gizli bilgi taşıdığı anlaşılan dosyaların satırları gelmez.

**Neler oldu.** Siz yokken ajanlarınızın ne yaptığını görebilmeniz için bilgisayar kısa bir defter tutar: hangi ajan başladı, çalışması sona erdi, soru sordu ya da kapandı ve ne zaman. İçinde sohbetten tek söz, soru ya da komut yoktur. Ajanın ve oturumunun adı durur; telefondan başlattığınız ajanın oturumu adını klasöründen alır. En çok yedi günü ya da 5.000 kaydı kapsar ve yalnızca sizin kullanıcı hesabınızın okuyabildiği bir dosyada durur. Telefon yalnızca nereye kadar baktığınızı saklar.

**Kendi panonuz.** Bilgisayarınızda bir pano kurarsanız telefon, adını verdiğiniz iki dosyada yazanları gösterir; yalnızca adını verdiğiniz telefonlarda, ve hiçbirini saklamaz.

**Bildirimler.** Bildirimler bugün yalnızca, bilgisayara uygulamanın yayımcısına ait anahtar kurulmuşsa çalışır; öteki bilgisayarlardan hiçbir şey gönderilmez ve uygulamada bu ayar görünmez. Siz açana kadar kapalıdır. Açtığınızda, bir ajan beklediğinde bunu Apple'a kendi bilgisayarınız söyler, Apple da bu telefona ulaştırır; arada bize ait bir sunucu yoktur. Apple kaç ajanın beklediğini, zamanını, bildirimin sesli olup olmadığını, ne zaman geçersiz kaldığını, hangi uygulama ve hangi telefon için olduğunu ve bilgisayarınızın ağ adresini görebilir. Bildirimin konusu, yani ajanın adı, soru ve komut mühürlüdür: anahtarı bilgisayarınızdan başka yalnızca telefonunuzdadır. Bilgisayar, telefonun Apple'daki adresini ve bu anahtarı siz bildirimleri kapatana ya da telefonun erişimini kesene kadar saklar; telefondan 14 gün hiç ses gelmezse kendisi siler.

**Kamera** yalnızca eşleştirme kodunu okumak için kullanılır. Kameranın görüntüsü kaydedilmez ya da gönderilmez.

**Silme.** Ayarlar'daki "Bu telefonun eşleştirmesini kaldır" düğmesi eşleştirmeyi ve bu notları telefondan siler. Bilgisayardaki `kovan-app revoke` komutu telefonun erişimini keser ve o telefon hakkında tutulanları siler. İşler bilgisayara aittir; siz silene kadar durur.

**Apple.** iPhone ayarlarında çökme verilerini uygulama geliştiricileriyle paylaşmayı seçtiyseniz, Apple çökme raporlarını bize iletir.

**Ajanlarınız** bilgisayarınızda çalışır. Onların kendi hizmetlerine gönderdikleri, sizinle o hizmetler arasındadır.

Uygulamaya bu sayfayı değiştiren bir özellik gelirse sayfa da aynı sürümde değişir. Sorularınız için özel bilgi yazmadan [bir kayıt açabilirsiniz](https://github.com/umitkacar/kovan-z-app/issues). Sorumlu: Ümit Kaçar, İstanbul, Türkiye. Kendi verilerinizle ilgili özel sorular ve bize yazdıklarınızın silinmesi için adres [bu sayfada](https://umitkacar.github.io/kovan-z/gizlilik).

Son değişiklik: 24 Aralık 2026.
