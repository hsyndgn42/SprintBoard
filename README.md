# SprintBoard

Scrum ekipleri için sprint planlama, kapasite, izin/mesai ve raporlama uygulaması. Tek bir Spring Boot servisi Angular arayüzünü de sunar. Veritabanı olarak yerel **H2** dosyası (varsayılan) veya **Oracle 19c** kullanılabilir.

Uygulamanın günlük kullanımı, ilk ayarlar ve süreçler için: **[Kullanım kılavuzu](KULLANIM_KILAVUZU.md)**

## Özellikler

| Alan | Neler yapılır |
| --- | --- |
| Roadmap | Proje, feature set ve genel (BAU) hedefleri; hedefe bağlı işlerin ilerlemesi ve efor analizi |
| Backlog | İş havuzu, öncelik, bağımlılık, Size/Story Point ve saat tahmini, defect ayrıntıları, filtreler ve sayfalama |
| Sprint | Sprint oluşturma, havuzdan iş alma, kişi atama, kapasite/efor dengesi, pano ve sprint günlüğü, engel (blocker) takibi |
| Kapasite | Çalışma düzeni, kişi bazlı saat/odak oranı, resmi tatil ve şirket izni takvimi, katılım tarihleri |
| İzin ve mesai | Admin doğrudan giriş, ekip üyesi talebi ve onayı, planlı/gerçekleşen mesai, hakediş bakiyesi |
| Defect ve Support | Defect rezervi, test/prod defect ayrımı, Support katılımı |
| Review ve raporlar | Sprint Review, üye/iş türü/roadmap raporları, gelecek iş yükü, HTML dışa aktarım |
| Kapanış | Sprint kapanışında anlık görüntünün dondurulması, tekrar eden işlerin yeniden planlanması |
| Slack | Defect, backlog isteği ve mesai mesajlarını onay kuyruğuna alma; günlük sprint özeti ve haftalık mesai raporu |
| Jira | Backlog işlerinden PBI, sprint görevlerinden alt görev açma; Jira sprint/epic bağlantısı; defect JQL gelen kutusu |
| Confluence | Sprint planı ve Backlog sayfalarını wikiye yayınlama |
| Hesaplar | ADMIN/USER rolleri, hesap–üye eşleştirme, giriş sınırlaması, şifre değiştirme, yerel admin kurtarma |
| Yedek | Tam ZIP yedek (H2), taşınabilir JSON ürün verisi dışa/içe aktarımı |

## Gereksinimler

| Araç | Sürüm | Ne için |
| --- | --- | --- |
| Java (JDK) | 21 | Derleme ve çalıştırma |
| Maven | 3.9+ | Derleme |
| Node.js / npm | 20.19+ | Arayüz derlemesi (Maven otomatik çağırır) |

Çalıştırmak için yalnız Java 21 yeterlidir; Maven ve Node yalnız derlemede gerekir.

## Derleme

Proje kökünde:

```powershell
mvn clean package
```

Maven sırasıyla `npm ci`, Angular production derlemesi ve Java testlerini çalıştırır. Çıktı: `target\sprintboard-service-0.1.0.jar`.

- Testleri atlamak için: `mvn clean package -DskipTests` (önerilmez).
- Çalışan uygulama JAR dosyasını kilitler. Yeniden derlemeden önce uygulamayı durdurun.
- Maven bağımlılıkları `.mvn/maven.config` gereği proje içindeki `.m2/` klasörüne indirilir (Git dışında).

## Çalıştırma

### H2 (yerel dosya, varsayılan)

```powershell
start-sprintboard.cmd
```

- Adres: `http://127.0.0.1:4181/`
- Veritabanı: `service\data\sprintboard.mv.db`
- Veritabanı dosyası yoksa betik, yanlışlıkla boş veriyle açılmamak için durur.
- İlk ve boş kurulum için: `start-sprintboard.cmd ilk-kurulum` (onay olarak `EVET` yazılır; mevcut veritabanını asla sıfırlamaz).
- Kapatmak için pencerede `Ctrl+C`.

Betik kullanmadan:

```powershell
java -jar target\sprintboard-service-0.1.0.jar
```

### Oracle 19c

Uygulama Oracle şemasını ilk açılışta Flyway ile kendisi oluşturur (`service/src/main/resources/db/oracle`). Kullanıcının kendi şemasında tablo, sequence ve index oluşturma yetkisi olmalıdır.

```powershell
$env:SPRINTBOARD_DB_URL = "jdbc:oracle:thin:@//HOST:1521/SERVIS_ADI"
$env:SPRINTBOARD_DB_USER = "KULLANICI"
$env:SPRINTBOARD_DB_PASSWORD = "<şifre>"
$env:SPRINTBOARD_PORT = "4182"        # isteğe bağlı
.\start-sprintboard.cmd
```

`SPRINTBOARD_DB_URL` tanımlıysa betik `oracle` profilini otomatik seçer. TNS tanımı kullanılıyorsa URL şu biçimde yazılabilir:
`jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL=TCP)(HOST=...)(PORT=1521))(CONNECT_DATA=(SERVICE_NAME=...)))`

Oracle ile ilgili notlar:

- Şifreyi dosyaya veya Git'e yazmayın; ortam değişkeniyle verin.
- H2'ye özgü otomatik tam ZIP yedek Oracle'da **kapalıdır**. Veritabanı yedeği Oracle tarafında (DBA/RMAN/Data Pump) alınmalıdır. JSON ürün verisi dışa aktarımı Oracle'da da çalışır.
- Her ekran birçok sorgu çalıştırır. Uygulama sunucusunun veritabanına ağ olarak yakın olması (düşük gecikme) sayfa hızını doğrudan etkiler.
- Slack/Jira/Confluence tokenları `service\data\*.key` anahtar dosyalarıyla şifrelenir. Uygulamayı başka sunucuya taşırken bu dosyaları da taşıyın.

### H2'den Oracle'a veri taşıma

1. H2 ile çalışan uygulamada **Ayarlar → Yedekleme ve geri yükleme → JSON yedeği indir** ile ürün verisini indirin.
2. Uygulamayı boş Oracle şemasıyla başlatın ve ilk admin hesabını oluşturun.
3. **Ayarlar → Yedekleme ve geri yükleme → Yedekten geri yükle** ile dosyayı seçin, önizlemeyi kontrol edin, `GERİ YÜKLE` yazıp **Yedeği uygula** deyin.
4. JSON; hesapları, Slack/Jira/Confluence ayarlarını ve tokenlarını, onay kuyruklarını ve wiki sayfa bağlantılarını **içermez**. Bunlar yeni kurulumda yeniden girilir. Ayrıntılar kullanım kılavuzunun *Yedekleme* bölümündedir.

## Yapılandırma

| Ortam değişkeni | Varsayılan | Açıklama |
| --- | --- | --- |
| `SPRINTBOARD_PORT` | `4181` | HTTP portu |
| `SPRINTBOARD_BIND_ADDRESS` | `127.0.0.1` | Dinlenen adres; varsayılan yalnız yerel erişim |
| `SPRINTBOARD_DB_PATH` | `./service/data/sprintboard` | H2 dosya yolu (uzantısız) |
| `SPRINTBOARD_DB_URL` / `_USER` / `_PASSWORD` | — | Oracle bağlantısı; `SPRING_PROFILES_ACTIVE=oracle` ile kullanılır |
| `SPRINTBOARD_AUTO_BACKUP_ENABLED` | `true` (Oracle'da `false`) | Otomatik tam ZIP yedek |
| `SPRINTBOARD_AUTO_BACKUP_DIRECTORY` | `./backups/scheduled` | Otomatik yedek klasörü |
| `SPRINTBOARD_SLACK_KEY_FILE` | `./service/data/slack-token.key` | Slack token şifreleme anahtarı |

Slack, Jira ve Confluence bağlantıları uygulama içinden (**Ayarlar → Entegrasyonlar**) yönetilir.

## Güncelleme

1. Uygulamada yedek alın (H2: **Şimdi yedek al**; Oracle: veritabanı yedeği ve JSON dışa aktarım).
2. Uygulamayı durdurun.
3. `git pull --ff-only` ve `mvn clean package` çalıştırın. Hata varsa devam etmeyin.
4. Uygulamayı aynı veritabanı ayarlarıyla yeniden başlatın. Yeni veritabanı değişiklikleri açılışta otomatik uygulanır.

## OpenShift (GitOps) kurulumu

`deploy/openshift/` altındaki manifestler uygulamayı OpenShift'te Oracle profiliyle çalıştırır. İmaj küme içinde `Dockerfile` ile derlenir (BuildConfig), Argo CD (OpenShift GitOps) manifestleri Git'ten uygular.

1. Değişiklikleri GitHub'a gönderin. BuildConfig `master` dalını derler; başka dal kullanılacaksa `deploy/openshift/buildconfig.yaml` içindeki `ref` ve `deploy/argocd-application.yaml` içindeki `targetRevision` değiştirilmelidir.
2. Proje ve gizli bilgileri oluşturun (Secret Git'e konmaz). Token anahtarları yerel kurulumdaki dosyalardan alınır; aynı anahtarlar verilmezse Slack/Jira/Confluence tokenları uygulamada yeniden girilmelidir:

   ```powershell
   oc new-project sprintboard
   oc create secret generic sprintboard-secrets `
     --from-literal=SPRINTBOARD_DB_URL="jdbc:oracle:thin:@//HOST:1521/SERVIS" `
     --from-literal=SPRINTBOARD_DB_USER="KULLANICI" `
     --from-literal=SPRINTBOARD_DB_PASSWORD="PAROLA" `
     --from-literal=SPRINTBOARD_SLACK_ENCRYPTION_KEY="$((Get-Content service\data\slack-token.key -Raw).Trim())" `
     --from-literal=SPRINTBOARD_JIRA_ENCRYPTION_KEY="$((Get-Content service\data\jira-token.key -Raw).Trim())"
   ```

3. Argo CD uygulamasını oluşturun: `oc apply -f deploy/argocd-application.yaml`. Argo CD'nin `sprintboard` projesini yönetme yetkisi olmalıdır (proje etiketi: `argocd.argoproj.io/managed-by=openshift-gitops`). Argo CD yoksa aynı manifestler `oc apply -k deploy/openshift` ile de uygulanabilir.
4. İlk derlemeyi izleyin: `oc logs -f bc/sprintboard`. Derleme bitince Deployment yeni imajla otomatik açılır. Adres: `oc get route sprintboard`.
5. OpenShift örneği açıldıktan sonra aynı Oracle ve Slack'e bağlı yerel örneği kapatın; aksi halde Slack mesajları ve zamanlanmış işler iki kez işlenir.

Notlar:

- Uygulama tek kopya (`replicas: 1`) çalışmalıdır.
- Küme npm veya Maven Central'a erişemiyorsa BuildConfig'e `NPM_REGISTRY` ve `MAVEN_MIRROR_URL` derleme argümanlarıyla kurum içi depo adresleri verilir.
- Jira/Confluence için kurumsal sertifikalar OpenShift'in güvenilen CA paketinden (`sprintboard-trusted-ca`) okunur.
- Kod güncellemesinde imaj kendiliğinden yeniden derlenmez; GitHub webhook tanımlanmadıysa `oc start-build sprintboard` çalıştırın.

## Proje yapısı

```text
frontend/                          Angular arayüzü
service/src/main/java/             Spring Boot servisleri
service/src/main/resources/db/migration/   H2 veritabanı değişiklikleri (Flyway)
service/src/main/resources/db/oracle/      Oracle şeması (Flyway)
service/src/test/                  Backend testleri
service/data/                      Çalışma verisi ve anahtarlar (Git dışında)
backups/                           Yedekler (Git dışında)
start-sprintboard.cmd              Windows başlatıcı
KULLANIM_KILAVUZU.md               Kullanım kılavuzu
Dockerfile, deploy/                OpenShift imajı ve GitOps manifestleri
```

## Güvenlik notları

- `service/data/`, `backups/`, `*.key` dosyaları ve yedekler Git'e gönderilmez (`.gitignore`). Bunları silmeyin; yalnız yetkili kişilerin erişebileceği yerde tutun.
- Yedek ZIP ve JSON dosyaları şifreli değildir; kişisel veri içerir.
- Aynı veritabanına veya aynı Slack uygulamasına bağlı iki uygulama örneğini aynı anda açık bırakmayın.
- Ağdan erişime açılacaksa HTTPS ve erişim kısıtlaması ayrıca sağlanmalıdır.
