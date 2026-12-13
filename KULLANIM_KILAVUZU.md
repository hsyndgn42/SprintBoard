# SprintBoard kullanıcı kılavuzu

Aralık 2026 sürümü. Bu kılavuz kurulumdan ilk ayarlara, roadmap–backlog–sprint akışından Review ve kapanışa, Slack/Jira/Confluence entegrasyonlarından yedekleme ve şifre kurtarmaya kadar admin ve ekip üyesinin tüm işlemlerini anlatır. Derleme, çalıştırma ve yapılandırma ayrıntıları [README](README.md) dosyasındadır. Örnek sayılar açıklama içindir.

## İçindekiler

1. [İlk kurulum ve ilk giriş](#ilk-kurulum-ve-ilk-giris)
2. [İlk ayarlar](#ilk-ayarlar)
3. [Roller ve temel kavramlar](#roller-ve-temel-kavramlar)
4. [Roadmap oluşturma](#roadmap-olusturma)
5. [Backlog yönetimi](#backlog-yonetimi)
6. [Sprint oluşturma ve başlatma](#sprint-olusturma-ve-baslatma)
7. [Sprinte iş ekleme ve atama](#sprinte-is-ekleme-ve-atama)
8. [Kapasite ve efor](#kapasite-ve-efor)
9. [Pano ve sprint günlüğü](#pano-ve-sprint-gunlugu)
10. [İşi sprintten çıkarma](#isi-sprintten-cikarma)
11. [İzin girme ve onaylama](#izin-girme-ve-onaylama)
12. [Mesai planlama ve gerçekleşen mesai](#mesai-planlama-ve-gerceklesen-mesai)
13. [Jira worklog](#jira-worklog)
14. [Defect ve Support rezervi](#defect-ve-support-rezervi)
15. [Review ve raporlar](#review-ve-raporlar)
16. [Sprint kapatma ve tekrar eden işler](#sprint-kapatma-ve-tekrar-eden-isler)
17. [Slack kullanımı](#slack-kullanimi)
18. [Jira ve Confluence](#jira-ve-confluence)
19. [Yedekleme, taşıma ve sorun giderme](#yedekleme-ve-sorun-giderme)
20. [Şifre değiştirme ve admin kurtarma](#sifre-degistirme-ve-admin-kurtarma)

<a id="ilk-kurulum-ve-ilk-giris"></a>
## İlk kurulum ve ilk giriş

### Uygulamayı açma

1. Uygulamayı [README derleme adımıyla](README.md#derleme) derleyin (`mvn clean package`).
2. Proje klasöründe `start-sprintboard.cmd` çalıştırın. Tarayıcı kendiliğinden açılır; varsayılan adres `http://127.0.0.1:4181/`.
3. Oracle kullanılacaksa önce `SPRINTBOARD_DB_URL`, `SPRINTBOARD_DB_USER` ve `SPRINTBOARD_DB_PASSWORD` ortam değişkenlerini tanımlayın; ayrıntı [README → Oracle 19c](README.md#oracle-19c) bölümündedir.
4. Mevcut veriyle açılan sistemde kendi kullanıcı adı ve parolanızla giriş yapın.
5. Genel bakışta sprintleri, Takım’da kişileri, Ayarlar’da yedek ve entegrasyon durumunu kontrol edin.

Uygulamayı kapatmak için başlatıcı penceresinde `Ctrl+C` kullanın. Aynı veritabanına bağlı ikinci bir uygulama örneği açmayın.

### Boş kurulum

1. **H2:** `start-sprintboard.cmd ilk-kurulum` çalıştırıp `EVET` yazın. Bu işlem yalnız veritabanı dosyası yoksa boş çalışma alanı oluşturur; mevcut veritabanını sıfırlamaz.
2. **Oracle:** Ortam değişkenlerini tanımlayıp `start-sprintboard.cmd` çalıştırın. Tablolar boş şemada ilk açılışta otomatik oluşturulur.
3. Tarayıcıda `admin` / `admin` ile giriş yapıp süper yönetici şifresini değiştirin. Takım, roadmap, backlog ve sprintler boş başlar; BAU şablonları ve iş türleri hazır gelir.
4. Eski verileri taşıyacaksanız şimdi [JSON ile geri yükleme](#json-ile-tasima) adımlarını uygulayın, sonra aşağıdaki ilk ayarları kontrol edin.
5. Taşıma yapmıyorsanız aşağıdaki ilk ayarları sırayla tamamlayın.

### Süper yönetici ve ekipler

Boş kurulumda tek hesap süper yöneticidir: kullanıcı adı `admin`, ilk şifre `admin`. İlk girişte uygulama yalnız **şifre değiştirme** ekranını açar; en az 12 karakterlik yeni şifre belirlenmeden başka ekrana geçilemez. Mevcut kurulum güncellendiğinde `admin` hesabı varsa süper yönetici olur ve şifresi değişmez. `admin` adı ayrılmıştır; PO veya ekip kullanıcısına verilemez.

Süper yönetici **Ekipler** sayfasından ekip açar (ekip kodu, ekip adı, PO kullanıcı adı ve geçici şifresi). PO ilk girişte şifresini değiştirir, ardından kendi ekibinin üyelerini, kullanıcılarını ve entegrasyonlarını tanımlar. Her ekibin sprint, backlog, takım, izin, mesai ve ayar verisi ayrıdır; bir ekibin kullanıcısı başka ekibin verisini görmez.

Süper yönetici üst bardaki **ekip seçiciden** çalışacağı ekibi seçer; sayfa seçilen ekiple yeniden yüklenir. Ekip **Pasife al** ile kapatılır: veri silinmez, ekip kullanıcıları giriş yapamaz, Jira/Slack işleri durur. **Aktifleştir** ile geri açılır.

Ortak tanımlar yalnız süper yöneticidedir: resmî tatiller (bütün ekipler için) ve alt tür kataloğu. PO, takvime yalnız kendi ekibine özel çalışılmayan gün ekler.

Üst sağdaki baş harflerinizden kendi parolanızı değiştirebilirsiniz. Admin parolası unutulduysa [yerel hesap kurtarma bölümünü](#sifre-degistirme-ve-admin-kurtarma) kullanın; canlı DB’yi sıfırlamayın.

**Koyu tema:** Üst sağdaki ay/güneş düğmesi açık ve koyu tema arasında geçiş yapar. Seçim yapılana kadar uygulama işletim sisteminin tema tercihini izler; seçiminiz bu tarayıcıda hatırlanır. Yazdırma, PDF ve indirilen HTML raporlar her zaman açık temada kalır.

<a id="ilk-ayarlar"></a>
## İlk ayarlar

Admin olarak aşağıdaki sırayı takip edin. Mevcut sistemi yedekten açtıysanız önce kayıtlı ayarları kontrol edin; aynı kişileri veya tatilleri yeniden oluşturmayın.

### 1 Ekip ve çalışma düzeni

**Ayarlar → Ekip ve çalışma düzeni** bölümünü açın. Ekip adı, çalışma haftası, günlük varsayılan saat ve odak ayarlarını kontrol edip kaydedin. Örneğin haftada beş çalışma günü ve günde 8 saat kullanılabilir. Kapasite bu kurallardan hesaplanır; takvimdeki her gün çalışma günü değildir.

### 2 Tahmin yöntemi

**Ayarlar → Tahmin yöntemi** bölümünden **Size + efor** veya **Story Point + efor** seçin. Bu ekip Size + efor kullanır. Size göreli büyüklük, saat kişi yüküdür; aralarında otomatik dönüşüm yapılmaz.

### 3 Takım ve kullanıcılar

1. **Takım → Üye ekle** ile kişiyi oluşturun veya mevcut kişinin **Profili düzenle** düğmesini kullanın.
2. Ad, unvan, uzmanlık/rol, çekirdek veya Support katılımı ve katılım tarihlerini kontrol edin. PO/Lead ve Architecture ekip sunumundaki rollerdir.
3. **Fotoğraf ekle/değiştir** ile PNG veya JPEG yükleyin. Fotoğraf DB’de ve yedekte tutulur. Review ekibinde çekirdek üyeler ve Architecture gösterilir; diğer Support üyelerinin de takımda fotoğrafı olabilir.
4. **Ayarlar → Kullanıcılar ve erişim** altında her kişiye ayrı hesap açın ve hesabı ilgili takım üyesiyle eşleştirin.
5. Hesap açarken rol seçin: ekip üyesi için **Kullanıcı (USER)**, planı yöneten kişi için **Yönetici (ADMIN)**, yalnız bakması gereken kişi için **Test (TEST)**. Takımdaki PO/Lead unvanı ile uygulamanın ADMIN yetkisi birbirinden bağımsızdır.
6. PO izindeyken işler aksamasın diye ikinci bir kişiye ADMIN verin. Rolü sonradan hesap satırındaki **Rol değiştir** ile değiştirebilirsiniz; değişiklik o kişinin açık oturumlarını kapatır.
7. Kimse kendi rolünü değiştiremez, kendini pasifleştiremez veya kendi parolasını buradan sıfırlayamaz. Son aktif yönetici düşürülemez veya pasifleştirilemez; bu sayede sistem yöneticisiz kalmaz. Test hesabı takım üyesine bağlanamaz.

Hesabı üyeye bağlanmamış kullanıcı kendi görev/izin/mesai işlemlerini yapamaz. Kişiyi pasifleştirmek geçmişi silmez; İzinler ve Fazla mesai kişi listelerinde pasif üyeler gösterilmez.

### 4 Çalışma takvimi

**Ayarlar → Çalışma takvimi** altında resmi tatil, şirket izni ve diğer çalışılmayan günleri girin. Tüm ekip veya ilgili kişi kapsamını doğru seçin. Bu ekibin kuralına göre yarım günlük resmi tatilleri de bir tam çalışılmayan gün olarak kaydedin.

Tüm ekibe verilen şirket tatilini takvimden girin; aynı günler için ayrıca herkese kişisel izin açmayın. Tarihi bilinen izin ve çalışılmayan günün çakışması hesaplamada dikkate alınır; tarihi belirsiz geçmiş izinleri elle kontrol etmek gerekir.

### 5 BAU varsayılanları ve iş türleri

**Ayarlar → BAU varsayılanları** altında yeni sprintte oluşacak şablonları ve kişi başı günleri düzenleyin. Team Meeting, Team Support, Training ve On Leave örneklerdir. Defect Support rezervini de planlama kararınıza göre kullanın.

Otomatik kişi eforu çekirdek ekip içindir; Support ve Architecture üyelerine otomatik saat yazılmaz. Şablon değişikliği geçmiş sprintleri yeniden hesaplamaz. Tatilli kısa sprintte Meeting/Support günlerini o sprintin kişi atamalarından gözden geçirin.

**Ayarlar → İş türleri** altında ihtiyaç duyulan alt kırılımları yönetin. DEV, DESIGN, ANALYZE, TEST, DEFECT ve BAU kategorilerini; TEST için fonksiyonel/E2E/regresyon/performance, DEFECT için TEST DEFECT/PROD DEFECT ayrımlarını kullanın.

### 6 Entegrasyonlar ve yedekleme

Slack, Jira ve Confluence isteğe bağlıdır; [Slack](#slack-kullanimi) ve [Jira ve Confluence](#jira-ve-confluence) bölümlerindeki ayarları tamamlayın. H2 kullanıyorsanız ilk ayarlarınızdan sonra **Ayarlar → Yedekleme ve geri yükleme** bölümünde son yedeğin başarılı olduğunu ve sonraki otomatik zamanı kontrol edin. Oracle kullanıyorsanız **JSON yedeği indir** ile bir kopya alın; veritabanı yedeği Oracle tarafında alınır.

<a id="roller-ve-temel-kavramlar"></a>
## Roller ve temel kavramlar

| Kavram | Anlamı |
| --- | --- |
| Roadmap | Proje, feature set veya genel hedef; birçok işi gruplar. |
| Backlog havuzu | Henüz sprintte olmayan, planlanabilir işler. |
| Sprint görevi | Bir backlog işinin sprintte planlanan görevi ve kişi atamaları. |
| BAU | Düzenli operasyon işleri; durum takibi yerine otomatik Done kabul edilir. |
| X destek | Kişinin destek katılımı; sayısal saat ve kapasite yükü değildir. |
| ADMIN | Plan, atama, hesap ve ayar yönetir; herkes için doğrudan izin/mesai girebilir ve talepleri onaylar. |
| Bağlı USER | Kendi atanmış işlerini ilerletir ve günlük ekler; kendi izin/mesai taleplerini ve backlog iş taleplerini admin onayına yollar. İzin, mesai, kapasite ve kişi raporlarında yalnız kendi bilgisini görür. |
| TEST | Yalnız görüntüler; hiçbir şeyi değiştiremez ve talep gönderemez. İzin, mesai ve kapasite bilgilerini görmez. |

Temel akış: **Roadmap hedefi → Backlog işi → Sprint görevi → Review ve kapanış**. Her işin roadmap bağlantısı zorunlu değildir. Genel BAU işlerini proje/feature set yerine **Genel türündeki BAU** hedefine bağlayın.

<a id="roadmap-olusturma"></a>
## Roadmap oluşturma

1. **Roadmap** ekranında yeni hedef oluşturma düğmesini açın.
2. Başlık ve açıklama girin; türü **Proje**, **Feature set** veya **Genel** seçin.
3. Varsa **Referans ID** alanına TC kodunu veya kurum içi referansı girin. Bu alan sistemin iç kimliğinden ayrıdır.
4. Durum, öncelik ve hedef tarihini belirleyip kaydedin.
5. Hedefi açıp **Backlog işi ekle** ile doğrudan o hedefe bağlı iş oluşturun. Mevcut backlog işlerinin roadmap seçimini de değiştirebilirsiniz.

Roadmap durumu elle yönetilir. Bir hedefi tamamlandı yapmak bağlı işleri veya sprinti otomatik kapatmaz. Proje eforunu **Raporlar → Roadmap eforu** bölümünden izleyin.

<a id="backlog-yonetimi"></a>
## Backlog yönetimi

### Yeni iş

1. **Backlog → Yeni iş** düğmesini açın.
2. İş adı, kapsam ve kabul ölçütü, iş tipi ve gerekli alt türü girin.
3. Roadmap seçin veya **Roadmap hedefine bağlı değil** bırakın.
4. Size ya da Story Point, tahmini saat, öncelik ve varsa bağımlılıkları doldurun.
5. Kaydedin. İş havuzda görünür; bu aşamada kişi atamak zorunlu değildir.

Kapsam ve kabul ölçütü, göreli tahmin veya bağımlılık eksiklikleri hazırlık uyarısı oluşturabilir. Sprinte alırken bunları düzeltin veya sunulan uyarıyı bilinçli olarak onaylayın.

### Backlog iş talebi

Kullanıcılar backlog’a doğrudan iş ekleyemez. **Backlog → Backlog taleplerim → + İş talebi** ile başlık, kapsam, iş tipi ve biliyorsa Roadmap hedefini yazıp **Onaya gönder** seçer. Talep, yöneticinin onay kuyruğuna düşer. Hesabın takım üyesine bağlı olması gerekmez; Test hesapları talep gönderemez.

Yönetici **Backlog talepleri** listesinde talebi açar; başlığı ve kapsamı düzeltebilir, alt kırılım, Size/Story Point, efor ve Roadmap seçer, **Onayla ve backlog’a ekle** ile iş havuzuna ekler. Reddederken gerekçe zorunludur. Talep sahibi kararı ve gerekçeyi kendi listesinde görür.

### Görünüm seçimi

| Seçenek | Gösterdiği kayıtlar |
| --- | --- |
| Havuz + aktif + planlanan | Havuz ve açık sprintlerin tüm işleri; kapanmış sprint sonuçları hariç. |
| Yalnız havuz | Yeni planlanabilecek işler ve oluşturulmuş devam kayıtları. |
| Yalnız aktif sprint | Devam eden sprintin işleri; o sprintte Done olan işler dahil. |
| Yalnız planlanan sprint | Henüz başlamayan sprintlere alınmış işler. |
| Havuz + aktif sprint | Havuz ve aktif sprint işleri. |
| Havuz + planlanan sprint | Havuz ve başlamayan sprintlerin işleri. |
| Aktif + planlanan sprint | Havuz hariç tüm açık sprint işleri. |
| Tüm işler | Havuz, sprint ve geçmiş Done/Undone kayıtları. |
| Done işler | Tamamlanmış işler. |

İş adına tıklayarak detay ve geçmişini açın. Havuzdaki işi düzenleyebilirsiniz. Sprintteki işin durumunu ve atamalarını sprint ekranından yönetin. Admin, açık sprint işinde görev adını düzenleyebilir; önceki ad günlüğe yazılır.

### Silme

Yalnız havuzdaki ve başka kayıtların bağlı olmadığı işlerde silme kullanılabilir. **Evet, işi sil** kalıcı silmedir; geri dönüş için yedek gerekir. Sprintten çıkarma ile aynı işlem değildir. Geçmişi veya bağımlılıkları olan işler sistem tarafından korunur.

### Backlog’u wikiye gönderme

1. Wiki’de Backlog için ayrı bir Confluence sayfası oluşturun. Sayfa adresindeki **pageId** değerini alın.
2. Admin olarak **Ayarlar → Entegrasyonlar → Confluence → Wiki yayınlama** bölümünü açın. Mevcut sprint planı bağlantısının adres, alan ve token bilgileri ortak kullanılır; kayıtlı tokenı tekrar girmeyin.
3. **Backlog · Sayfa ID** alanına kimliği yazın, entegrasyonu açıp kaydedin. Hedef sayfa aynı Confluence alanında bulunmalı; sprint üst sayfası veya bir sprintin plan sayfası olmamalıdır. Token sahibinin hedef sayfayı görüntüleme ve düzenleme yetkisi gerekir.
4. Backlog’da paylaşmak istediğiniz görünümü ve filtreleri seçin. Örneğin **Yalnız havuz**, **Havuz + planlanan sprint** veya belirli bir Roadmap.
5. **Wikiye gönder** düğmesine basın. Önizlemede hedef sayfa başlığını, kapsamı, iş sayılarını ve tabloyu kontrol edin. Ekrandaki sayfa numarasından bağımsız olarak **filtrelere uyan tüm kayıtlar** gönderilir.
6. **Wiki sayfasını güncelle** düğmesine basın. Hedef sayfanın mevcut içeriği bu görünümle değiştirilir; başlığı korunur. Her gönderim aynı sayfanın yeni sürümünü oluşturur.

Wiki çıktısında havuz/planlanan/aktif iş sayıları ve iş türlerine göre tablolar bulunur. Tablolarda iş adı, türü, roadmap, öncelik, durum/sprint, kayıtlı tahmin ve varsa Jira PBI bağlantısı gösterilir. Tahminler gerçekleşen çalışma süresi değildir. İzin işleri, kişisel izin bilgileri, kabul ölçütleri ve iç notlar gönderilmez.

Önizlemeden sonra seçilen işler, bağlantı ayarları veya wiki sayfası değişirse gönderim durur; önizlemeyi yenileyin. Önizleme 15 dakika geçerlidir. Gönderim sonucu belirsiz bir bağlantı hatasında tekrar göndermeden önce wiki sayfasını kontrol edin. Gönderim manueldir; Backlog’daki sonraki değişiklikler kendiliğinden wikiye aktarılmaz.

<a id="sprint-olusturma-ve-baslatma"></a>
## Sprint oluşturma ve başlatma

1. Admin olarak **Sprintler → Yeni sprint** seçin.
2. Sprint adını, başlangıç ve bitiş tarihini girin. **Hedef isteğe bağlıdır**, daha sonra ekleyebilirsiniz. Bitiş günü hesaplamaya dahildir; kapasitede yalnız çalışma takvimine uyan günler sayılır.
3. **Sprint oluştur** düğmesine basın. Sprint **Planlanan** bölümüne gelir, mevcut aktif sprint değişmez.
4. Otomatik BAU işlerini ve kişi saatlerini kontrol edin. On Leave izinlerden türetilir; normal görev eforu gibi artırılmaz.
5. Kapasiteyi ve iş atamalarını hazırlayın.
6. Hazır olduğunda **Sprinti başlat** seçin. Önce mevcut aktif sprintin kapanışını tamamlayın.

Örnek: Pazartesi–cuma çalışan ekipte 6–26 Ekim 2026 aralığı, iki sınır da dahil, tatil ve izin düşülmeden önce 15 çalışma günüdür.

### Sprint bilgilerini düzeltme

Admin, planlanan veya aktif sprintin üstündeki **Sprinti düzenle** düğmesinden ad, hedef ve tarih aralığını değiştirebilir. Kapalı sprintin sabit kapanış kaydı değiştirilemez. Tarih değişikliği kapasiteyi yeniden hesaplar; görev eforları, elle ayrılan günler ve planlı mesai kendiliğinden değiştirilmez. Mevcut izin, mesai talebi veya günlük çalışma notunu dışarıda bırakan tarih aralıkları reddedilir. Düzenlemeden sonra Kapasite ve Planlama sekmelerini kontrol edin.

Fazla mesai, İzin, sprint Planlama, Efor matrisi, Review ve Sprint günlüğündeki ana bölümler başlıklarına tıklanarak açılır/kapanır. Başlığa klavyeyle gelip Enter veya Space de kullanabilirsiniz. Kapalı bölümlerin verileri silinmez; Review yazdırılırken bölümler açılır, yazdırma sonrasında önceki görünüm geri gelir. HTML çıktısının kapsamı değişmez.

<a id="sprinte-is-ekleme-ve-atama"></a>
## Sprinte iş ekleme ve atama

### Havuzdan alma

1. Aktif veya planlanan sprinti açıp **İş ekle → Backlog’dan seç** seçin.
2. İşi seçin ve hazırlık uyarılarını değerlendirin.
3. Aktif sprinte ekliyorsanız sprinte alma gerekçesini yazın. Gerekliyse **Acil / plansız iş** seçin; sonradan gelen her iş otomatik acil değildir.
4. **Sprinte ekle** ile kaydedin.
5. **Planlama** sekmesinde işin atamalarını açın; kişileri seçip her biri için saat veya **X destek** girin ve **Atamaları kaydet** seçin.

### Doğrudan yeni iş

**İş ekle → Yeni iş oluştur** ile iş alanlarını ve kişi eforlarını aynı pencerede doldurabilirsiniz. **Oluştur ve sprinte ekle** hem backlog bağlantısını hem sprint görevini oluşturur; önce Backlog sayfasına gitmeniz gerekmez.

Defect için efor kaynağını ayrıca seçin. Rezervden karşılanan bölüm ile ek yük ayrımı [Defect bölümünde](#defect-ve-support-rezervi) açıklanır.

<a id="kapasite-ve-efor"></a>
## Kapasite ve efor

**Kapasite** kişi satırında ayrılan gün, izin, çalışılmayan gün, planlı mesai, kapasite, atanan saat ve farkı gösterir. **Gün düzenle** ile sprintte ayrılacak günü değiştirebilirsiniz. Kişisel çalışma saatleri/katılım ayarlarını Takım ekranından kontrol edin.

- Fark = kullanılabilir kapasite − atanan plan. Pozitif fark boş kapasite, negatif fark kapasite üzerinde plan anlamına gelir.
- Onaylanan izin kapasiteyi azaltır; atanmış işlerin saatlerini otomatik azaltmaz.
- Çekirdek ekip kapasitesi ile çekirdek planı karşılaştırın. Dış Support planı ayrı katkıdır; çekirdek kapasiteye eklenmez.
- X destek 0 saatlik katılımdır; görev listelerinde görünür, saat toplamını artırmaz.
- Kapasite üzerinde plan yapılabilir; bu tek başına veri hatası değildir. İş azaltma, destek alma veya planlı mesai kararını ayrıca verin.
- **Efor matrisi** iş–kişi dağılımını topluca kontrol etmek içindir; mesai hakediş defteri değildir.

Örnek: 15 gün × 8 saat = 120 saat kapasitede 4 gün BAU + 11 gün teslimat toplam 120 saattir. 1 gün izin onaylanırsa kapasite 112 saate düşer; aynı iş planı korunursa fark −8 sa olur.

<a id="pano-ve-sprint-gunlugu"></a>
## Pano ve sprint günlüğü

**Pano** üzerinde işi Yapılacak, Devam ediyor, Done veya Undone durumuna ilerletin. Bağlı kullanıcı kendi atanmış işlerini, admin yetkili olduğu işleri yönetir.

- **Undone** seçerken açıklama girin. Undone işin tamamlanmadığını belirtir; doğrudan havuza gönderme işlemi değildir.
- **Engel bildir** ile gerekçe kaydedin. Engel ayrı bir işaretlemedir, görev durumunu değiştirmez. Çözüldüğünde **Engeli kaldır** ve çözüm notunu kullanın; Done/Undone öncesinde engeli kaldırın.
- BAU durumları otomatik Done kabul edilir; normal durum kontrolü beklemeyin.
- **Sprint günlüğü** altında ilgili görev ve güne çalışma notu ekleyin. Notlar sprintte gün bazında görülebilir. Durum ve kapsam işlemlerinin denetim izi ayrıca tutulur.

<a id="isi-sprintten-cikarma"></a>
## İşi sprintten çıkarma

1. Admin olarak açık sprintin **Pano** sekmesinde ilgili işi veya detayını açın.
2. **Backlog’a geri gönder** düğmesini seçin.
3. Gerekçeyi yazın; varsa yerine alınan acil işi ilişkilendirin.
4. Onay kutusunu işaretleyip işlemi tamamlayın.

İş Undone yapılmadan havuza döner. O sprintteki görev ve kişi atamaları kaldırılır; kapsam geçmişindeki kopyası korunur. Tekrar sprinte alındığında kişi atamalarını yeniden planlayın. Done işlerde ve otomatik BAU şablonlarında bu düğme gösterilmez; kapalı sprintler düzenlemeye açık değildir. Bağlı kayıtlar varsa sistemin koruma uyarısını izleyin.

<a id="izin-girme-ve-onaylama"></a>
## İzin girme ve onaylama

### Admin doğrudan izin girişi

1. **İzinler** ekranında yeni izin kaydını açın.
2. Üyeyi ve sprinti seçin.
3. **Yıllık izin**, **Mesai hakedişinden izin** veya **Şirket izni (hakedişten düşmez)** seçin.
4. Kullanılan çalışma günü sayısını girin. Tarihler biliniyorsa başlangıç ve bitişi de girin; hafta sonu ve tatilleri izin gününe eklemeyin.
5. Mesai izninde yeni kayıt için **Yeni kullanım — bakiyeden düş** seçin. **Geçmiş bakiyede zaten düşülmüş** yalnız doğrulanmış tarihsel kayıtlar içindir.
6. **İzni kaydet** ile tamamlayın; kişinin sprint kapasitesini kontrol edin.

### Ekip üyesi talebi

Üyeye bağlı USER, **İzinler → İzin talebi** üzerinden aktif sprintini, türü, sprint içindeki tarihleri, gün sayısını ve açıklamasını girip **Onaya gönder** seçer. Admin, izin taleplerinden onaylar veya reddeder ve karar gerekçesi girer.

Bekleyen/reddedilen talep kapasiteyi veya bakiyeyi etkilemez. Onaydan sonra izin kaydı oluşur; mesai izniyse kullanım da tek kez düşer. Aynı talebi ayrıca doğrudan izin olarak kaydetmeyin.

### On Leave ve sonradan izin

İzinler sprintin **On Leave** görünümüne yansır; ayrıca On Leave görevine saat atamayın. İzin kapasiteden bir kez düşülür ve görev eforuna eklenmez. Sprint ortasında onaylanan izin, mevcut atamalar sabit kaldığı için kapasite aşımı yaratabilir. Bu durumda planı yeniden değerlendirin.

Admin, uygun kayıtta düzenle/sil işlemlerini kullanabilir. Sabit kapanışlı sprintlerin gün ve tarih bilgileri korunur; geçmiş tür düzeltmesinin bakiye etkisini kontrol edin.

<a id="mesai-planlama-ve-gerceklesen-mesai"></a>
## Mesai planlama ve gerçekleşen mesai

### Planlı mesai

1. Aktif veya planlanan sprintte **Kapasite** sekmesini açın.
2. Kişi satırında **Planlı mesai ekle** seçin.
3. Saat, varsa ilgili görev ve notu girin. Kapasite önizlemesini kontrol edip kaydedin.
4. Yanlış giriş veya vazgeçme durumunda **Planlı mesaileri yönet** üzerinden düzenleyin veya silin.

Planlı mesai kapasiteyi artırır; gerçekleşen mesai veya hakediş oluşturmaz. “Mesai” adında ayrı bir görev açmak gerekmez. Gerçek işlere kişi eforu atayın. Plan düzenleme/silme kapasiteyi günceller; gerçekleşmiş mesaiyi silme işlemi değildir.

### Gerçekleşen mesai ve admin onayı

Kişi çalışmayı yaptıktan sonra uygulamadaki **Mesai talebi** ile veya Slack mesai kanalından bildirir. Admin onay ekranında kişiyi/sprinti, saati ve ilgili görevi kontrol eder; **planlı mesaiyle eşleştirir** veya **plansız** olarak ayırır. Karar gerekçesiyle onayladığında gerçekleşen mesai ve hakediş oluşur.

Admin ayrıca **Fazla mesai → Mesai kaydı** ile istediği aktif üye için doğrudan giriş yapabilir. Aynı çalışma hem talepten onaylanıp hem doğrudan kaydedilmemelidir. Plan/gerçekleşen eşleştirmesi gereken durumlarda onay akışını kullanın.

| Gösterge | Anlamı |
| --- | --- |
| Planlanan | Önceden ayrılan mesai saati. |
| Gerçekleşen | Onaylanan veya admin tarafından kaydedilen çalışma. |
| Kalan | Planın henüz gerçekleşmeyen kısmı. |
| Aşan | Aynı plana bağlı gerçekleşenin planı geçen kısmı. |
| Plansız | Önceden ayrılmış plana bağlanmayan gerçekleşen mesai. |

Örnek: 16 saat plan, 12 saat gerçekleşen → 4 saat kalan. Gerçekleşen 20 saate çıkarsa 4 saat aşan görünür. Gerçekleşen saat kapasiteye veya görev eforuna ikinci kez eklenmez; fazla kapasite kararı ayrıca yönetilir.

### Mesai izni ve Roadmap bağlantısı

Mesai hakedişinden izin kullanımı **İzinler** sayfasından girilir. Fazla mesai ekranında ikinci kullanım kaydı açmayın. Kişi listesinde toplam mesai saati ve kullanılan hakediş günü; isme tıklayınca sprint bazlı döküm görünür.

Mesai kaydında görev seçildiğinde görevin o andaki Roadmap bağlantısı saklanır. **Genel / göreve bağlanmadı** kayıtları projeye dağıtılmaz. Roadmap raporunda mesai ayrı kolondur; görev planına eklenerek iki kez sayılmaz. Görev planı fiili zaman ölçümü değildir.

<a id="jira-worklog"></a>
## Jira worklog

**Worklog** ekranı, sprintte size atanmış işlerin saatlerini Jira’ya gün gün ve kendi adınıza tek seferde girer. Hesabınızın bir takım üyesine bağlı olması gerekir; Test hesapları bu ekranı görmez.

### Kişisel token

Jira’nın worklog’u token sahibinin adına yazdığı için herkes kendi tokenını kullanır; Tempo da kaydı aynı token ile sizin adınıza açar. Jira’da profil → **Personal Access Tokens** bölümünden token oluşturun, **Worklog → Jira tokenı** alanına yapıştırıp **Tokenı kaydet** seçin. Uygulama tokenın kime ait olduğunu Jira’ya sorar; takım üyenizdeki Jira kullanıcı adıyla eşleşmezse kaydetmez. Token şifreli saklanır, ekrana geri gelmez. Süresi dolunca yeni tokenı aynı alana yapıştırıp **Tokenı yenile** seçin.

### Worklog girme

1. Sprinti seçin. Tablo, gönderilecek saatleri iş × gün olarak gösterir.
2. Çalışma günleri sprintin ilk gününden son gününe kadardır; hafta sonu, resmi tatil ve tarihli izinleriniz düşülür. Her gün çalışma takvimindeki gün uzunluğuna kadar doldurulur.
3. BAU işleri (toplantı, destek vb.) her güne eşit yayılır. Diğer işler sırayla yerleşir: biten işler önce, sonra devam edenler ve yapılacaklar. Bir güne sığmayan iş ertesi güne devam eder.
4. Saat kaynağı işteki atama eforunuzdur. Worklog, işin size ait Jira alt görevine yazılır. Uygulamada alt görev bağlantısı yoksa gönderirken PBI altında size atanmış alt görev aranır; Jira PBI’a worklog kabul etmediği için alt görev bulunamazsa o işin kayıtları hatalı işaretlenir, Jira’da kendinize alt görev açıp tekrar deneyin. BAU işlerinde Jira’da tek alt görev (BAU sorumlusunun) bulunduğundan, kendi alt göreviniz yoksa saatleriniz bu alt göreve yazılır; Tempo kaydı yine sizin adınıza açılır. Günü doldururken Tempo’da o günlere daha önce girilmiş saatleriniz (elle girilenler veya başka sprintten gelenler) okunur ve günden düşülür; tabloda **Tempo’da zaten girilmiş** satırında görünür. Tempo okunamazsa ekranda uyarı çıkar ve gün 8 saati aşmasın diye gönderim yapılmaz. Jira kaydı olmayan işler uyarı olarak listelenir ve gönderilmez. Sprinte sığmayan saatler de uyarıyla gösterilir.
5. **Worklog gir** seçin. Kayıtlar sıraya alınır ve arka planda yaklaşık saniyede bir Tempo’ya gönderilir; ekrandaki sayaçlar ilerlemeyi gösterir. Tempo, Jira’nın kendi worklog ekranından farklı olarak geçmiş günlere ve kapanmış işlere de kayıt kabul eder.

Sprint başında bir kez göndermeniz yeterlidir. Sonradan efor artar veya yeni iş atanırsa tekrar **Worklog gir** dediğinizde yalnız eksik saatler eklenir; gönderilmiş veya sıradaki saatler tekrar gönderilmez. Hatalı kayıtlar **Hatalıları tekrar dene** ile yeniden gönderilir veya **Gönderilmeyenleri iptal et** ile silinir. Jira’ya ulaşmış worklog’lar buradan geri alınmaz; gerekirse Jira’da düzeltin.

<a id="defect-ve-support-rezervi"></a>
## Defect ve Support rezervi

1. Planlamada **BAU → Defect Support** işine ilgili kişilerin rezerv saatlerini ayırın. Team Support’tan pay ayırıyorsanız oradaki saatleri aynı miktarda azaltın.
2. Gelen hatayı **DEFECT → TEST DEFECT** veya **PROD DEFECT** olarak açın; ortamı, önem derecesini ve bildiren bilgisini kontrol edin.
3. Sprinte alırken **Efor kaynağı** olarak o sprintin Defect Support rezervini seçin ve kişi eforlarını planlayın.
4. Aynı kişinin rezervinden karşılanan efor ikinci kez plan yükü oluşturmaz. Tamamen rezerv içinde kalan defect, acil iş veya kapsam artışı sayılmaz; geri çıkarılması da kapsam azalışı sayılmaz. Hareketi silinmez, akış geçmişinde **Rezerv içi** olarak görünür. Review, kapsam raporu ve HTML çıktıları aynı ayrımı kullanır. Rezerv dışındaki veya rezervi aşan ek efor, aktif sprintte acil/plansız yük olarak ayrılır.
5. Defecti normal pano durumlarıyla takip edin. Done olduğunda çözülmüş/kapanmış kabul edilir; ayrı doğrulayan kişi adımı yoktur.

Örnek: 16 saat rezerv ve bunun içinde 6 saat defect, toplamda 22 saat plan değildir. 16 saatlik planın 6 saati defectlere ayrılmıştır. Defect sayıları ve TEST/PROD çözüm durumu Review ve raporlarda ayrıca görünür.

<a id="review-ve-raporlar"></a>
## Review ve raporlar

### Sprint Review

Sprintin **Review** sekmesi o sprinti bir anlatı sırasıyla gösterir: sprint kimliği, yönetici özeti, planlanan/tamamlanan karşılaştırması, teslim edilen işler, tamamlanmayanlar, kapsam değişimi, riskler ve istisnalar, metrik tanımları. Üstteki **Bölümler** çipleriyle doğrudan ilgili bölüme atlayabilirsiniz.

- Teslimat oranı BAU hariçtir. BAU işler Review’de otomatik Done kabul edilir.
- Göreli tahmin dağılımı BAU hariç gösterilir.
- Mesai o sprintin gerçekleşen/planlanan saatleridir; tüm dönemlerin bakiyesi değildir.
- Dış Support / Architecture kişi saatleri Defect Support rezervinden farklıdır.

#### Yönetici özeti ve metriklerin okunması

Her kartın altında o metriğin formülü, birimi ve kapsamı yazar.

- **`0` ile `—` aynı şey değildir.** `0` gerçekten sıfır olduğunu, kesik çerçeveli `—` ise verinin kayıtlı olmadığını gösterir. Örneğin kapsam takibi yapılmamış bir sprintte "Kapsama eklenen" `—` olur; "hiç eklenmedi" anlamına gelmez.
- Paydası sıfır olan oranlar hesaplanmaz, `—` gösterilir. Teslimat işi olmayan bir sprintte Done oranı üretilmez.
- Birleşik bir "sağlık skoru" **üretilmez**. Renkler durum yargısı değil, kategori ayrımı içindir.
- **Riskler ve istisnalar** yalnız kayıtlı koşullardan türetilir (blokajlı iş, atanmamış iş, tahminsiz iş, prod defect, kapsam takibinin kapalı olması). Sebep, sorumlu, performans yorumu veya aksiyon önerisi üretilmez.

#### Toplantıda sunma

- **Sunum modu** düğmesi ekranı tam ekran toplantı görünümüne alır. Uygulama menüsü gizlenir; sprint, takım ve tarih bilgisi üst şeritte kalır. Bölümler otomatik açılır.
- Çıkmak için **Sunumdan çık (Esc)** düğmesini veya `Esc` tuşunu kullanın. Çıkışta odak yeniden giriş düğmesine döner.
- Slayt otomatik ilerlemez; bilgi hover ile gizlenmez. İşletim sisteminde "hareketi azalt" seçiliyse geçiş efektleri uygulanmaz.

#### Dışarı aktarma ve yazdırma

- **Sprint özeti HTML indir** çevrimdışı açılabilen, tek dosyalık bir rapor üretir. Dış CSS, font, JavaScript veya internet bağlantısı gerektirmez; uygulama çalışmıyorken de açılır.
- Veri bulunmayan bölümler bu çıktıdan çıkarılır; boş kart basılmaz.
- **PDF / Yazdır** A4 düzeninde çıktı verir. Düğmeler ve menü basılmaz, arka plan açık renge döner.
- Slack’e gönderilen Review HTML’i aynı sprint için ayrıca kişi mesai ve izin özetlerini içerir.
- Fotoğraflar çıktıya gömülür; eski HTML dosyası kendiliğinden güncellenmez. Son durumu göstermek için yeniden üretin.

### Retro

Retro sprint içinde bir sekme değil, sol menüde ayrı bir sayfadır (**Ürün → Retro**). Notlar ve aksiyonlar sprintten bağımsız, tek yerde tutulur; sprint kapansa da takip sürer.

- **Retro notları:** İyi gidenler, iyileştirilecekler ve serbest notlar ortak alanlardır. Admin düzenler ve **Retro notlarını kaydet** seçer; diğer kullanıcılar okur. Eski sürümde sprint bazında girilmiş notlar, ilk kayda kadar en yeni sprint üstte olacak şekilde birleştirilmiş gösterilir; kaydedince ortak not olur.
- **Aksiyonlar:** Admin **+ Retro aksiyonu** ile başlık, açıklama, sorumlu, hedef tarih ve durum girer. Açık, devam eden, tamamlanan, geciken ve sorumlusu olmayan aksiyon sayıları üstte görünür; arama, durum, sorumlu ve “yalnız gecikenler” filtreleri vardır.
- **Düzenleme ve silme:** Aksiyonlar ince satırlar halinde, sayfa başına 10 tane listelenir; durum ve butonlar satırın sağındadır. Admin **Düzenle** ile tarih, sorumlu ve durumu değiştirir; açık aksiyonu **Tamamla** ile tek tıkla kapatır; **Sil** ile kaldırır. Silinen aksiyona bağlı backlog işi silinmez.
- **Backlog bağlantısı:** Aksiyon mevcut bir backlog işine bağlanabilir veya **Backlog işi oluştur** ile havuza yeni iş açılabilir. İş sprinte veya kişiye otomatik atanmaz; aksiyon durumu ile işin durumu ayrıdır.
- Eski sürümde bir sprint altında açılmış aksiyonlarda **Kaynak sprint** bilgisi görünür. Eski `/sprints/…/retro` bağlantıları Retro sayfasına yönlenir.

### Rapor sekmeleri

1. **Raporlar** ekranını açın.
2. İlgili sekmeyi seçin; sprint/dönem ve varsa kişi filtrelerini uygulayın.
3. Grafik ve tabloyu birlikte değerlendirin.
4. O sekmenin **HTML indir** düğmesiyle filtrelenmiş çıktıyı alın. HTML tarayıcıdan yazdırılarak PDF’e çevrilebilir.

| Sekme | Kullanım |
| --- | --- |
| Acil işler / kapsam | Sprint içinde eklenen ve çıkarılan işlerin etkisi. |
| Sprint teslimatı | Done/Undone sonuçları ve sprint karşılaştırması. |
| Kişi dağılımı | İş sayısı, efor, Size ve sonuç dağılımı. |
| Katılım bağlamı | Kişinin kapasitesi, izni ve X destek katılımı. |
| İş tipleri | DEV, DESIGN, ANALYZE, TEST, BAU ve alt türler. |
| Roadmap eforu | Proje/feature set başına görev planı ve ayrı mesai kolonu. |
| Kapasite trendi | Çekirdek kapasite, çekirdek plan ve ayrı Support planı. |
| Gelecek iş yükü | Havuz ve planlanan işlerin, BAU sonrası gelecek kapasiteyle karşılaştırılması. |
| Defect | TEST/PROD kırılımı, açık/çözülen işler ve trend. |
| Mesai | Kişi ve sprint bazlı mesai, kullanılan mesai izni ve plan/gerçekleşen trendi. |

Kişi raporunu tek başına performans sıralaması olarak okumayın; izin, rol, iş büyüklüğü ve destek katkısı farklıdır. Kişisel izin/mesai ve fotoğraf içeren çıktıları yalnız uygun kitleyle paylaşın.

### Gelecek iş yükünü okumak

1. **Raporlar → Gelecek iş yükü** sekmesini açın. **Bakılacak dönem** alanından 3, 6 veya 12 dönem seçin.
2. Üstteki üç değeri birlikte okuyun: **Bekleyen iş yükü**, **İşlere ayrılabilir kapasite** ve **Toplam iş / kapasite**. Altındaki kısa sonuç, işlerin kapasiteye sığıp sığmadığını açıklar.
3. **İş yükünün dağılımı**, DEV/Design/Test gibi iş tiplerindeki saatleri; **Ekibin hangi alanı dolu?**, kişilerin uzmanlığına göre yük ve kapasiteyi gösterir. Toplam kapasite yeterliyken belirli bir uzmanlıkta kapasite yetmeyebilir.
4. **Sprintlere göre tahmini doluluk** bölümünde mavi alan kayıtlı sprint planıdır. Taralı turkuaz alan, havuzdan uygun uzmanlıkla alınabilecek saatlerdir. Henüz sprint oluşturulmamışsa satırda **Tahmini tarihler** yazar. Bu dağılım görev atamaz ve sprint oluşturmaz.

**Hesap ayarları** kapalı gelir. Başlangıç tarihini, henüz sprint yokken kullanılacak dönem uzunluğunu ve kişi başı BAU gününü burada değiştirebilirsiniz. Ardından sağ üstte **Hesapla** düğmesine basın. Kayıtlı sprintlerin kendi tarihleri ve BAU planı önceliklidir.

**İşlere ayrılabilir kapasite** = çekirdek ekip kapasitesi − çalışılmayan günler − kayıtlı izinler + kapasiteye dahil planlı mesai − BAU. Dökümü **Kapasite nasıl hesaplandı?** bölümünden açabilirsiniz. Tam katılım, çalışma düzeni ve odak oranı kullanılır. Bekleyen izin talepleri henüz düşülmez; Support ve Architect kapasitesi eklenmez.

**Bekleyen iş yükü**, havuzdaki ve planlanan sprintlerdeki açık teslimat işleridir. Aktif sprint, Done/Undone ve BAU işleri hariçtir. Atama varsa atanmış saatler, yoksa saat tahmini kullanılır. Size / Story Point saate çevrilmez. Dış Support ve Defect Support rezervindeki saatler tekrar çekirdek yüküne eklenmez.

Tahmini eksik işler ve seçili tarihlerin dışına planlanan saatler ayrıca belirtilir. Bilinen yükün kapasiteye sığması, tahmini eksik işlerin de sığacağı anlamına gelmez. İşlerin ayrıntısı Backlog sayfasından yönetilir; bu rapor ve **HTML indir** çıktısı yalnız özet ve grafikleri içerir.

<a id="sprint-kapatma-ve-tekrar-eden-isler"></a>
## Sprint kapatma ve tekrar eden işler

### Kapanış

1. Pano sonuçlarını, engelleri, kişi atamalarını, izin/mesai taleplerini ve Review’ü kontrol edin.
2. Admin olarak aktif sprintte **Sprinti tamamla** seçin.
3. **Kapanış önizlemesi** içindeki Done, Undone, kapasite ve yeni backlog sayısını inceleyin.
4. Yeniden planlanacak tamamlanmamış işlerde **Backlog’a taşı** seçimini bırakın; yalnız geçmişte kalacakları kaldırın.
5. Kontrol/onay seçimini tamamlayıp kapanışı kaydedin.

Todo ve Devam ediyor teslimat işleri Undone kapanır; BAU otomatik Done olur. Seçilen tamamlanmamış iş için yeni, önceki işe bağlı bir backlog kaydı oluşur. İşaretlenmeyen Undone kayıt otomatik olarak yeni havuz işi olmaz. Sonraki sprintin BAU işleri kendi şablonlarından oluşur; BAU ayrıca taşınmaz.

Kapanış, görev/atama/kapasite ve tahmin yöntemini sabitler. Sonradan yapılan ekip veya ayar değişikliği bu kapanış görünümünü yeniden yazmaz. Kapalı sprinti normal ekranlardan yeniden açma akışı yoktur; hata varsa önce yedek alıp kontrollü düzeltme talep edin.

### Tamamlanmış işi yeniden yapmak

1. **Backlog → Done işler** veya **Tüm işler** görünümünde eski işi bulun.
2. **Yeni iş olarak tekrarla** düğmesini kullanın.
3. Oluşan yeni kaydı **Yalnız havuz** görünümünde açın; adını, kapsamını, tahminini, Roadmap ve bağımlılıklarını yeni ihtiyaca göre düzenleyin.
4. Yeni sprinte alın ve kişileri/saatleri yeniden atayın.

Eski Done sonucu ve geçmiş sprint korunur; eski işi tekrar Yapılacak yapmayın. Devam/tekrar bağlantısı detay geçmişinde izlenebilir. Düğmeye her basış yeni bir iş oluşturabileceğinden mükerrer kayıt açmayın.

<a id="slack-kullanimi"></a>
## Slack kullanımı

### İlk bağlantı

1. Tarayıcıda **https://api.slack.com/apps** adresini açın ve SprintBoard için kullanılan Slack uygulamasını seçin. Listede göremiyorsanız uygulamanın yöneticisinden yetki veya token isteyin.
   - **Bot token (`xoxb-…`):** sol menüde **OAuth & Permissions → Bot User OAuth Token**.
   - **App token (`xapp-…`):** **Settings → Basic Information → App-Level Tokens**. Yoksa **Generate Token and Scopes** ile `connections:write` kapsamlı bir token üretin.
   - **Çalışma alanı kimliği (T…)** ve **kanal kimlikleri (C…):** Slack’te kanal adına tıklayınca açılan pencerenin en altından kopyalanır.
2. Slack uygulamasında **Settings → Socket Mode**’u etkinleştirin. App token bağlantı iznine, bot da kullanılacak kanalların mesaj olayları ve gerekli okuma/yazma izinlerine sahip olmalıdır.
3. Açık kanal mesajları için `message.channels` / `channels:history`; ad soyad çözümü için `users:read`; mesaj için `chat:write`, Review HTML yüklemesi için `files:write`, alındı tiki için `reactions:write` izinlerini kontrol edin. Özel kanal kullanılacaksa özel kanal olay/erişim izinlerini de ayrıca yapılandırın.
4. İzin değişikliğinden sonra uygulamayı çalışma alanına yeniden kurun; botu defect, mesai, backlog ve sprint durum kanallarına ekleyin.
5. **Ayarlar → Slack entegrasyonu** içinde çalışma alanı kimliği, defect, mesai ve backlog kanal kimlikleri ile tokenları girin. Backlog kanalını boş bırakırsanız bu kanal dinlenmez; üç giriş kanalı birbirinden farklı olmalıdır.
6. **Kaydet ve dinle** seçin ve durumun **Bağlı** olduğunu kontrol edin. “Slack token geçersiz veya iptal edilmiş” uyarısında ilgili tokenı yeniden üretip girin. Tokenlar şifreli saklanır; sonraki kayıtlarda alanları boş bırakmak mevcut tokenı silmez.

Tokenı belgeye, Git’e veya mesaja yapıştırmayın. Sunucunun Slack’e dış ağ bağlantısı açık olmalıdır. Socket Mode kullanımı uygulamanın ağa güvenli yayımlandığı anlamına gelmez.

### Defect mesajı

Defect şablonu Ayarlar’da düzenlenebilir. Şablondaki virgüllü değerler izin verilen seçeneklerdir; gerçek mesajda her alan için **tek değer** gönderin. Örnek:

```text
#defect
Tür: TEST
Başlık: OTP kodu gelmiyor
Ortam: SAT
Önem: HIGH
Hedef: BACKLOG
```

Yeni mesaj **Backlog’daki Slack onay bölümüne** düşer. Admin alanları kontrol ederek onaylar veya reddeder; geçerli onaydan önce iş oluşturulmaz. Hedef SPRINT ise aktif sprint ve efor/rezerv kararını onayda kontrol edin. Bildiren, onaylayan admin değil Slack mesajını gönderen kişidir.

Defect’ler yalnız Jira’dan alınacaksa **Backlog → Defect bildirimleri** başlığındaki **Kanal aktif/pasif** düğmesiyle Slack defect kanalını pasife alın. Pasifken kanala gelen mesajlar kuyruğa alınmaz; yeniden aktif edildiğinde pasif dönemdeki mesajlar geriye dönük çekilmez.
### Backlog iş isteği

Ekip, backlog kanalına yeni bir ana mesaj göndererek iş talep edebilir:

```text
#backlog
Tür: DEV
Başlık: İş listesine CSV indirme eklensin
Açıklama: Filtrelenmiş işleri dosya olarak indirebilmek istiyoruz.
```

Tür alanı DEV, DESIGN, ANALYZE, TEST veya BAU olabilir. Ayarlar’daki **Backlog iş isteği şablonu** ile izin verilen türleri daraltabilir ve örnek metinleri değiştirebilirsiniz; Tür, Başlık ve Açıklama alan adları korunur. Şablondaki virgüllü liste seçenekleri tanımlar; gerçek mesajda **tek tür** yazılır. Açıklama birden fazla satır olabilir. Defect ve izinler kendi akışlarından girilir.

Admin, **Backlog → İş istekleri** bölümünü açar. Gönderenin adı ve kaynak Slack mesajını kontrol eder; başlık/açıklamayı düzenler, alt türü, Size veya Story Point’i, tahmini eforu ve varsa Roadmap’i seçer. **Onayla ve backlog’a ekle** yalnız bir havuz işi oluşturur; sprinte kendiliğinden eklemez. **Reddet** iş oluşturmadan isteği sonuçlandırır. Kararlar denetim kaydında saklanır, onaylanan ve reddedilen istekler filtrelenebilir; listeler sayfalıdır. Aynı Slack mesajının yeniden ulaşması ikinci bir iş oluşturmaz.

Hatalı formatta gelen isteği admin onay ekranında **Mesajı düzelt** ile düzeltebilir; ardından ayrıca onaylar. Onay kuyrukları ve Slack bağlantı ayarları tam sunucu yedeğine dahildir; taşınabilir JSON iş verisi yedeğine dahil değildir.

### Haftalık mesai ve hakediş raporu

**Ayarlar → Slack → Haftalık mesai ve hakediş raporu** bölümünden otomatik gönderimi, günü ve saati yönetin. Varsayılan Pazartesi 09:00, Türkiye saatidir; hedef kayıtlı mesai kanalıdır. İlk kurulumda bir sonraki gönderim zamanı planlanır. **HTML önizle** paylaşım yapmadan raporu indirir. **Şimdi gönder** kanal ve kişisel veri onayından sonra mesajı ve HTML dosyasını gönderir; son gönderim durumu aynı bölümde görünür.

Rapor önceki tamamlanmış Pazartesi–Pazar haftasının mesaisini ve mesaiden izin kullanımını, ayrıca aktif kişilerin güncel toplamlarını ve hakediş bakiyelerini gösterir. Planlanan ve bekleyen mesai hakedişe eklenmez; yıllık/şirket izni mesai kullanımı sayılmaz. Tarihi bilinmeyen eski/doğrudan mesailer yalnız genel toplamdadır. Tarihsiz veya haftaları aşan izinler haftaya tahminle dağıtılmaz; HTML’in kayıt kontrolünde açıklanır. Bakiye haftanın kapanış bakiyesi değil, gönderim anındaki güncel bakiyedir.

Servis kapalıysa yeniden açılınca en son zamanı gelmiş haftalık rapor gönderilir; eski haftalar için toplu mesaj yağmuru oluşmaz. Gönderim sonucu belirsizse otomatik tekrar yapılmaz; önce kanalı kontrol edin. Dosya için `files:write`, kanal üyeliği ve kayıtlı Slack bağlantısı gerekir.

### Kaçırılan mesajlar ve geçmiş tarama

Slack dinlemesi açıkken defect, mesai ve backlog kanalları arka planda taranır. İlk tarama son 7 günü kapsar; sonraki taramalar veritabanındaki son tamamlanan noktadan devam eder. Kesintide kalan sayfalar yeniden başlatmada korunur. Aynı çalışma alanı + kanal + mesaj kimliği ikinci kayıt oluşturmaz; alındı tiki kayıt tekilleştirmenin kaynağı değildir.

**Geçmiş mesajları tara** bölümünde başlangıç ve bitiş (dahil) seçip taramayı başlatın. Bir seferde en fazla 91 gün seçilebilir; daha eski dönemler ayrı taranabilir. İşlem Slack hız sınırlarına uyarak sayfa sayfa sürer. Okunan/eşleşen sayıları ve hata/yeniden deneme durumu aynı bölümde görünür; eşleşen sayı önceden alınmış mesajları da içerir.

Şablona uyan ana mesajlar mevcut admin onay kuyruklarına gelir; otomatik onaylanmaz. Geçerli kayıtlar için ✅ sıraya alınır; hatalı format admin düzeltmesini bekler. Yanıtlar ve bot mesajları alınmaz. Zaten alınmış bir mesajın Slack’te düzenlenmesi mevcut kaydı değiştirmez; uygulamadaki düzeltme ekranını kullanın. Slack’te silinen veya saklama süresi dolan mesajlar kurtarılamaz. Kanallar değişirse eski kanala ait bekleyen tarama durdurulur. Tarama ilerlemesi ve gönderim günlüğü tam sunucu yedeğindedir; taşınabilir JSON aktarımına dahil değildir.

### Mesai mesajı

Mesai kanalına, Ayarlar’daki sabit şablona uygun yeni mesaj gönderin:

```text
#mesai
Sprint: 16
Tarih: 2026-10-17
Saat: 4
Açıklama: Backlog çalışması
```

Her mesaj tek gün içindir. **Fazla mesai** sayfasındaki Slack onay bölümünde admin göndericiyi üyeyle, mesaiyi görevle ve varsa planlı mesai kaydıyla eşleştirir. Sonra onaylar. Görev/plan eşleştirmesi mesaj metninden tahmin edilmez.

Mesai tarihi `2026-10-5` veya `2026-1-5` gibi tek haneli gün/ay içerebilir; uygulama bunları sırasıyla `2026-10-05` ve `2026-01-05` olarak kaydeder. Takvimde olmayan günler kabul edilmez.

Hatalı veya henüz onaylanmamış mesai bildirimini açıp **Mesajı düzelt** seçin. Sprint, tarih, saat veya açıklamayı düzenleyip **Doğrula ve kaydet** düğmesine basın. Orijinal Slack mesajı ve gönderen kimliği değişmez; düzeltme admin adıyla denetim günlüğüne kaydedilir. Bu adım hakediş oluşturmaz. Ardından kişi/sprint, görev ve planlı/plansız eşleştirmesini kontrol edip **Onayla ve hakedişe ekle** seçin. Mesai tarihi seçilen sprintin içinde ve en geç bugün olmalıdır. Sonuçlanmış bildirimler bu ekrandan düzenlenemez.

Yalnız yeni ana mesajlar alınır; Slack’te yanıt yazmak veya eski mesajı düzenlemek yeni kayıt sayılmaz. Mesai, defect ve backlog format hatalarını admin uygulamadaki **Mesajı düzelt** ile giderebilir. Backlog sayfasında defect için **Onay kuyruğu**, iş istekleri için **İş istekleri** bölümünden bildirimi açın. **Doğrula ve kaydet**, içeriği güncel kanal şablonuna göre doğrular ve onay bekleyen duruma getirir; henüz iş oluşturmaz. Ardından tahmin/hedef alanlarını kontrol edip ayrıca onaylayın. Orijinal mesaj, gönderen ve Slack bağlantısı korunur; değişiklik, admin ve zaman bilgisiyle denetim günlüğüne yazılır. Onaylanan/reddedilen mesaj düzenlenemez. Başka admin mesajı değiştirmişse listeyi yenileyip güncel içeriği kontrol edin.

Geçerli defect, mesai ve backlog mesajı onay kuyruğuna kaydedildikten sonra bot, kaynak mesaja **✅** ekler. Bu işaret **“uygulama aldı, admin onayı bekliyor”** anlamındadır; admin onayı veya işin Done olduğu anlamına gelmez. Formatı hatalı mesajlara tik eklenmez; admin düzeltmesi geçerli olarak kaydedildiğinde alındı tiki sıraya konur. Slack izin/bağlantı hatasında onay kaydı korunur, tik arka planda yeniden denenir; Ayarlar’da bekleyen tik sayısı ve hata görünür. Uygulama yeniden başlasa da bekleyen işlemler korunur. Güncelleme öncesi eski mesajlar geriye dönük işaretlenmez.

### Günlük sprint paylaşımı

**Ayarlar → Slack entegrasyonu → günlük sprint özeti** bölümünde kanal, saat, etkinlik ve hafta sonu seçimini yönetin. Bu ekip için hedef her gün Türkiye saatiyle 08:00’dir. Servis açık olmalı ve tek aktif sprint bulunmalıdır.

Admin, sprintin **Review → Slack’e gönder** düğmesiyle istediği zaman seçili sprintin o anki özetini ve Review HTML’ini gönderebilir. Göndermeden önce kanalı ve kişisel mesai/izin bilgilerinin paylaşılacağını kontrol edin. Gönderilmiş dosya sonraki değişikliklerle yenilenmez; yeni paylaşım gerekir.

<a id="jira-ve-confluence"></a>
## Jira ve Confluence

Her iki entegrasyon da admin tarafından **Ayarlar → Entegrasyonlar** altından yönetilir. Tokenlar şifreli saklanır ve ekrana geri getirilmez; alanı boş bırakarak kaydetmek kayıtlı tokenı korur. **Tokenı sil** entegrasyonu kapatır; Jira’da veya wikide açılmış kayıtlar silinmez.

### Jira bağlantısı

1. Jira’da profil menüsündeki **Personal Access Tokens** bölümünden bir kişisel erişim tokenı oluşturun.
2. **Ayarlar → Entegrasyonlar → Jira bağlantısı** içinde Jira adresini (`https://…`), proje anahtarını, isteğe bağlı board kimliğini ve tokenı girin.
3. **Bağlantıyı test et** ile bağlanan kullanıcıyı, projeyi ve alt görev tiplerini kontrol edin. Test sonucunda listelenen alt görev tiplerinin id’lerini ve zorunlu alanları **Alan varsayılanları** JSON’undaki `subtaskTypeByCategory` ve `subtaskExtraFields` eşlemelerine yazın.
4. **Defect çekme** bölümünde defect’lerin atandığı **Jira kullanıcı adını**, **Test defect sorgusunu** (varsayılan: TDEF projesinde durumu Open olanlar) ve **Prod defect sorgusunu** (varsayılan: DEF projesinde durumu Open olanlar) girin. Sorgular sizin tokenınızla çalışır; göremediğiniz kayıt gelmez.
5. **Jira entegrasyonunu etkinleştir** seçip **Kaydet**.

Etkinleştirildikten sonra:

- Backlog işleri için Jira PBI kaydı açılır; işin Jira anahtarı Backlog listesinde görünür. Açılamayan kayıtlar için satırdaki yeniden deneme düğmesini kullanın.
- Sprint sayfasında **Jira’da açık sprinti bağla** ile sprint Jira sprintine bağlanır; sprint görevleri Jira’da alt görev olarak açılır ve durumlar eşitlenir.
- BAU işlerinin PBI ve alt görevleri sprint başlatılınca Jira’da In Progress’e çekilir. Sprint kapatılınca Done biten bütün işlerin (BAU dahil) önce alt görevleri, sonra PBI’ı Jira’da Done’a ilerletilir; Undone işler Jira’da açık kalır. İş akışı izin vermezse not düşülür, o kaydı Jira’dan elle kapatın.
- Sprintten çıkarılan işin PBI’ı Jira’da da backlog’a taşınır; alt görevleri PBI ile birlikte gider ve açık kalır. İş yeniden bir sprinte alınırsa PBI o Jira sprintine taşınır ve aynı kişinin açık alt görevi yeniden kullanılır.
- Jira saniyede tek istek kabul ettiği için gönderimler sıraya alınır; sonuç birkaç saniye sonra görünür.

### Jira defect kuyruğu

**Backlog → Jira defect'leri** bölümündeki **Aktif** düğmesiyle defect çekmeyi açın. Uygulama 10 dakikada bir, iki sorgudan birine uyan ve ayarlardaki kullanıcıya atanmış defect’leri onay kuyruğuna alır; prod sorgusundan gelenler kuyrukta “Prod defect” olarak işaretlenir ve Prod Defect türüyle önerilir. Sorgulardan biri hata verirse diğeri yine çalışır; **Şimdi çek** beklemeden çalıştırır. Kuyrukta, reddedilmiş veya backlog başlığında anahtarı geçen bir defect ikinci kez alınmaz.

Admin defect türünü, önemi, ortamı, eforu ve hedefi (Backlog veya aktif sprint) kontrol edip onaylar. Oluşan işin başlığı Jira anahtarıyla başlar (`TDEF-123 …`), kabul kriterinde Jira bağlantısı ve TC görev numarası bulunur. Önem ve ortam Jira’daki öncelik ve “case found in” alanından önerilir; ortam alanı için **Alan varsayılanları** JSON’una `defectCaseFoundInFieldId` yazılabilir. Kuyruk pasife alındığında mevcut kayıtlar silinmez, yalnız yeni çekme durur.

### Confluence (wiki) bağlantısı

1. Confluence’ta profil menüsündeki **Personal Access Tokens** bölümünden bir token oluşturun.
2. **Ayarlar → Entegrasyonlar → Confluence → Wiki yayınlama** içinde Confluence adresini, alan (space) anahtarını ve tokenı girin.
3. **Sprint planları · Üst sayfa ID:** her sprintin plan sayfası bu sayfanın altında açılır.
4. **Backlog · Sayfa ID:** Backlog için ayrı bir wiki sayfası açıp adresindeki `pageId` değerini girin. Bu sayfa sprint üst sayfasıyla aynı olamaz.
5. **Bağlantıyı dene**, ardından **Entegrasyonu aç** seçip **Kaydet**.

Sprint planını yayınlamak için sprint detayında **Wikiye gönder** düğmesine basın. İlk gönderimde üst sayfanın altında sprint adıyla bir sayfa oluşturulur; sonraki gönderimler aynı sayfayı günceller. Düğmenin yanında wikiye en son ne zaman gönderildiği (Türkiye saati) her zaman görünür; Backlog sayfasında da aynı bilgi **Wikiye gönder** düğmesinin yanındadır. Sprint kapandıktan sonra da düğme kalır: kapanıştan sonra bir kez **Wiki sayfasını güncelle** seçerek sayfaya “Tamamlandı” durumunu ve son Done/Undone sonuçlarını yazın. Sistem taşındıktan veya JSON ile geri yüklendikten sonra uygulama, sprint üst sayfasının altındaki aynı başlıklı sayfayı bulup günceller. Aynı başlıklı sayfa başka bir yerdeyse gönderim durur; o sayfayı taşıyın veya yeniden adlandırın. Backlog yayını için [Backlog yönetimi](#backlog-yonetimi) bölümündeki *Backlog’u wikiye gönderme* adımlarına bakın.

**“Confluence istek sınırına ulaşıldı” / “Rate limit exceeded”** uyarısı, Confluence sunucusunun kısa sürede yapılan istekleri sınırladığını gösterir. Birkaç dakika bekleyip **tek sefer** tekrar deneyin; art arda basmak bekleme süresini uzatır.

<a id="yedekleme-ve-sorun-giderme"></a>
## Yedekleme, taşıma ve sorun giderme

**Ayarlar → Yedekleme ve geri yükleme → Şimdi yedek al** manuel tam yedek oluşturur. Son deneme/başarı ve sonraki otomatik zamanı aynı bölümden kontrol edin. Otomatik tam yedekler 00:00, 08:00 ve 16:00’da alınır; başarılı yeni yedekten sonra 10 günden eskiler temizlenir. Servis kapalıysa o saatte yedek alınamaz.

Oracle kullanan kurulumda tam ZIP ve otomatik yedek yoktur; veritabanı yedeği Oracle tarafında alınır. Ek güvence için düzenli olarak **JSON yedeği indir** kullanın.

### Tam ZIP yedeği geri yükleme (H2)

1. Uygulamayı durdurun; mevcut `service\data\sprintboard.mv.db` dosyasını ve `service\data\*.key` anahtarlarını ayrı güvenli bir konuma kopyalayın.
2. Tam ZIP’i ayrı geçici bir klasöre açın. İçindeki `database.zip` arşivinden `.mv.db` dosyasını çıkarın.
3. Veritabanını `service\data\sprintboard.mv.db` yoluna, paketteki `slack-token.key` dosyasını `service\data\` altına yerleştirin.
4. `start-sprintboard.cmd` ile başlatın. Farklı konum gerekiyorsa `SPRINTBOARD_DB_PATH` değişkenini uzantısız yol olarak ayarlayın.
5. Sprintleri, fotoğrafları, izin/mesai toplamlarını, hesapları ve Slack bağlantısını kontrol edin.

Tam ZIP, ekrandaki JSON geri yükleme alanına verilmez.

<a id="json-ile-tasima"></a>
### JSON ile geri yükleme ve başka kuruluma taşıma

JSON yedeği sprint, backlog, roadmap, takım, izin, mesai, Review, retro, takvim, kapasite ve ürün ayarlarını taşır. H2’den Oracle’a geçişte de bu yöntem kullanılır.

**Ekip yedeği:** PO’nun indirdiği JSON yalnız kendi ekibinin verisini içerir ve yalnız aynı ekip koduna geri yüklenir; başka ekibin yedeği reddedilir, diğer ekipler etkilenmez. Resmî tatiller ve alt tür kataloğu ortak olduğu için ekip yedeğiyle değişmez. Bütün sistemin tam yedeği ve geri yüklemesi yalnız süper yöneticidedir.

1. Kaynak sistemde **Ayarlar → Yedekleme ve geri yükleme → JSON yedeği indir** seçin.
2. Hedef sistemde admin olarak giriş yapıp **Yedekten geri yükle** ile dosyayı seçin. Önizlemede mevcut ve yedekteki kayıt sayılarını karşılaştırın.
3. `GERİ YÜKLE` yazıp **Yedeği uygula** deyin. Birleştirme yapılmaz; hedefteki ürün verisi yedekle değiştirilir. Uygulamadan önce mevcut verinin güvenlik kopyası sunucunun `backups` klasörüne yazılır.
4. “Mevcut veri önizlemeden sonra değişti” uyarısı gelirse dosyayı yeniden seçip önizlemeyi yenileyin.

JSON yedeği aşağıdakileri **taşımaz**; geri yüklemeden sonra hedef sistemde yeniden yapın:

| Taşınmayan | Yapılacak |
| --- | --- |
| Giriş hesapları ve parolalar | **Ayarlar → Kullanıcılar ve erişim** altında hesapları açın. |
| Hesap–üye eşleştirmeleri | Geri yükleme bağlantıları kaldırır; her hesabı yeniden ilgili takım üyesine bağlayın. |
| Slack, Jira, Confluence ayarları ve tokenları | Entegrasyon ayarlarını yeniden girin ([Slack](#slack-kullanimi), [Jira ve Confluence](#jira-ve-confluence)). |
| Slack onay kuyrukları ve tarama geçmişi | Yeni kurulum son 7 günün kanal mesajlarını yeniden tarar. Eski sistemde zaten işlenmiş mesajlar kuyruğa yeniden düşebilir; bunları **Reddet** ile kapatın. |
| Wiki sayfa bağlantıları | İlk **Wikiye gönder**de mevcut sayfa başlığından bulunur (bkz. [Jira ve Confluence](#jira-ve-confluence)). |
| Denetim günlüğü | Hedef sistemin kendi günlüğü korunur. |

Taşımadan sonra eski sistemi kapatın. Aynı Slack uygulamasını dinleyen iki kurulum mesajları paylaşır ve çift bildirim gönderebilir.

| Durum | Kontrol |
| --- | --- |
| Düğme görünmüyor | ADMIN/USER/TEST rolü, hesap–üye bağlantısı, kendi atamanız, sprintin kapalı olup olmadığı ve BAU otomatik yönetimi. |
| Kapasite planın altında | İzin/tatil, ayrılan gün, günlük saat/odak, çekirdek–Support ayrımı ve planlı mesai. |
| Mesai var ama proje raporunda yok | Onay durumu, görev bağlantısı ve kayıt anındaki Roadmap bağlantısı. |
| Slack mesajı gelmedi | Bağlı durumu, botun kanal üyeliği, izinler, kanal kimliği, yeni ana mesaj ve şablon formatı. |
| HTML eski bilgi gösteriyor | Yeni dosya üretin veya Slack’ten yeniden gönderin; eski dosya sabit çıktıdır. |
| Veri eksilmiş gibi görünüyor | Yeni iş girmeden servis/DB yolunu kontrol edin. DB silmeyin ve eski seed ile yeniden kurmayın; tam yedekle karşılaştırma isteyin. |
| Giriş yapılamıyor | Kullanıcı etkinliği, parola ve süreli giriş engeli. Şifre unutulduysa aşağıdaki [Şifre değiştirme ve admin kurtarma](#sifre-degistirme-ve-admin-kurtarma) bölümünü kullanın. |

Kayıt sayısı arttığında sayfalama ve filtreleri kullanın. Ekranda yalnız ilk sayfanın görünmesi verinin kaybolduğu anlamına gelmez.

<a id="sifre-degistirme-ve-admin-kurtarma"></a>
## Şifre değiştirme ve admin kurtarma

Not: Aşağıdaki yerel kurtarma aracı yalnız H2 dosya veritabanında çalışır. Oracle kullanan kurulumda başka bir ADMIN hesabı şifreyi sıfırlayabilir; tek admin hesabı kilitlendiyse veritabanı yöneticisiyle birlikte çalışın.

### Oturum açıkken kendi şifrenizi değiştirme

Üst bardaki baş harflerinize tıklayın (**Şifremi değiştir**). ADMIN ve USER aynı formu kullanır. Mevcut şifre, yeni şifre ve tekrarı gerekir. Yeni şifre en az 12 karakter, UTF-8 olarak en fazla 72 bayttır ve eskisinden farklı olmalıdır. USER bu işlemle başka hesabı veya ürün verisini değiştirme yetkisi kazanmaz.

Başarılı değişiklikte bu oturum hemen kapanır; diğer oturumlar sonraki isteklerinde reddedilir. Önceden gösterilmiş ekran içeriği uzaktan silinmez. Yeni şifreyle yeniden giriş yapın.

Hesap başına varsayılan 15 dakikada en fazla 5 değişiklik isteği vardır (başarılı, geçersiz form veya yanlış mevcut şifre dahil). Bu sayaç giriş sayacından ayrıdır ve veritabanında tutulur; çıkıp giriş yapmak veya servisi yeniden başlatmak sıfırlamaz. Engelde HTTP 429 ve `Retry-After` döner. Ayarlar’daki hesap geçmişine başarılı değişiklik, giriş geçmişine reddedilen değişiklik yazılır; şifreler kayda alınmaz.

### Şifre unutulduğunda: yalnız yerel ürün sahibi

Bu **web üzerinden kimlik doğrulamasız sıfırlama değildir.** HTTP kurtarma ucu, gizli varsayılan şifre veya kurtarma hesabı yoktur. Yetki sınırı, veritabanı dosyasına işletim sistemi düzeyinde erişimdir: o dosyayı okuyup değiştirebilen kişi zaten tüm ürün verisine ve parola özetlerine erişebilir. Bu nedenle DB klasörü, JAR ve yedekler yalnız ürün sahibinin OS hesabına açık olmalıdır. Araç ek bir OS doğrulaması veya PIN sormaz; mevcut oturumun dosya yetkilerine güvenir. Merkezi kimlik/OCP kurtarma çözümü değildir.

1. SprintBoard servisini normal biçimde kapatın. Açık veritabanının kilidini bırakmadan kurtarma çalışmaz. **Kilit dosyasını silmeyin; başka Java uygulamalarını kapatmayın.**
2. Kendi etkileşimli PowerShell/terminalinizde proje köküne geçip çalıştırın:

   ```powershell
   java -jar target\sprintboard-service-0.2.0.jar --recover-admin
   ```

3. Mevcut `.mv.db` dosyasının tam yolunu girin. Varsayılan kurulumda bu, proje kökündeki `service\data\sprintboard.mv.db` dosyasıdır. `SPRINTBOARD_DB_PATH` ile farklı bir konum kullanıyorsanız onun yolunu girin; araç varsayılan dosyayı tahmin etmez. Yalnız bu ürünün `sa` / boş DB parolalı, yerel dosya kurulumu desteklenir.
4. Mevcut **etkin ADMIN** kullanıcı adını, ardından tam `RECOVER kullanıcıadı` onayını girin. USER, pasif veya var olmayan hesaplar kabul edilmez; hesap oluşturulmaz ve rol değiştirilmez.
5. Yeni şifreyi iki kez girin. Terminal şifreyi göstermez. Şifreyi komut satırı argümanına, ortam değişkenine, dosyaya veya sohbete yazmayın. Yönlendirilmiş giriş / etkileşimsiz çalıştırma reddedilir.
6. Araç, şifreyi değiştirmeden önce DB’nin yanına benzersiz `admin-recovery-<id>.zip` yedeğini H2 `BACKUP TO` ile alır. Yedek oluşmazsa hesap güncellenmez. Başarıda yalnız ilgili şifre özeti ve oturum sürümü değişir; `ADMIN_RECOVERED` denetim kaydı aynı transaction’a yazılır. Ürün verileri, diğer hesaplar ve giriş sınırları korunur.
7. Başarı mesajını ve yedek yolunu gördükten sonra servisi normal biçimde açıp yeni şifreyle giriş yapın. Daha önce giriş sınırına takıldıysanız kalan süreyi bekleyin; kurtarma o sayacı silmez.

Başarısızlıkta sırayla kontrol edin: servis kapalı mı, yol doğru mu, OS erişimi var mı, hesap etkin ADMIN mi, onay metni doğru mu, şifre kuralları sağlanıyor mu. Sonuçtan emin değilseniz kurtarmayı tekrar tekrar çalıştırmayın; normal başlatıp yeni şifreyle bir kez deneyin. Başarısız bir işlemin yedeği klasörde kalabilir; **yedeğin varlığı tek başına kurtarmanın başarılı olduğu anlamına gelmez.**

### Kurtarma yedeğini koruma ve geri dönüş

Bu ZIP **şifrelenmiş değildir**; tüm ürün verisini ve parola özetlerini içerir. JSON ürün yedeğiyle karıştırmayın, Git’e veya ekibe göndermeyin, özel erişimli bir klasörde saklayın.

Geri dönüş ancak açık bir geri yükleme kararıyla yapılmalıdır: servisi kapatın, mevcut `.mv.db` dosyasını farklı güvenli bir adla koruyun, ZIP’i ayrı ve boş bir klasöre açın, beklenen `.mv.db` dosyasını doğrulayın ve **servis kapalıyken** doğru konuma koyun. Aynı uygulama sürümüyle başlatın. Tüm ürün ve hesap durumu yedek anına döner, eski parola yeniden geçerli olur ve sonraki kayıtlar kaybolur. Canlı dosyanın üzerine ZIP açmayın; otomatik canlı geri yükleme yapılmaz.
