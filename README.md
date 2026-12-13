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
| Jira | Backlog işlerinden PBI, sprint görevlerinden alt görev açma; Jira sprint/epic bağlantısı; atanmış açık defect'leri onay kuyruğuna çekme (aktif/pasif); kişisel tokenla sprint worklog'unu gün gün tek seferde girme |
| Confluence | Sprint planı ve Backlog sayfalarını wikiye yayınlama |
| Hesaplar | ADMIN/USER/TEST rolleri, yedek admin, kullanıcıların onaylı backlog iş talepleri, kişisel veri (izin/mesai/kapasite) görünürlüğü, hesap–üye eşleştirme, giriş sınırlaması, şifre değiştirme, yerel admin kurtarma |
| Çoklu ekip | Süper yönetici (`admin`, ilk girişte şifre değişimi zorunlu), Ekipler sayfası, üst barda ekip seçici, ekip başına ayrı veri/ayar/entegrasyon, ekibi pasife alma, ortak resmî tatil ve alt tür kataloğu. Tasarım: [docs/multi-team.md](docs/multi-team.md) |
| Yedek | Tam ZIP yedek (H2), taşınabilir JSON ürün verisi dışa/içe aktarımı (süper yönetici: tüm sistem, PO: yalnız kendi ekibi) |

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

Maven sırasıyla `npm ci`, Angular production derlemesi ve Java testlerini çalıştırır. Çıktı: `target\sprintboard-service-0.2.0.jar`.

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
java -jar target\sprintboard-service-0.2.0.jar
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
2. Uygulamayı boş Oracle şemasıyla başlatın, `admin` / `admin` ile girip süper yönetici şifresini değiştirin.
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

## OpenShift kurulumu

Uygulama OpenShift'te tek pod olarak, Oracle profiliyle çalışır. İmaj küme içinde `Dockerfile` ile derlenir. Kurulum ve güncelleme OpenShift web konsolundan yapılır; `oc` gerekmez.

| Dosya | İçerik |
| --- | --- |
| `deploy/openshift/sprintboard.yaml` | Temel imaj kopyaları (ImageStream), uygulama ImageStream'i, BuildConfig, ConfigMap'ler, Deployment, Service, Route |
| `deploy/openshift/secret.example.yaml` | Veritabanı bilgileri ve token şifreleme anahtarları için Secret şablonu (doldurulmuş hali Git'e konmaz) |
| `deploy/docker/maven-settings.sh` | Derleme sırasında küme proxy'sini Maven'a aktarır |

### Kurulumdan önce kontrol edilecekler

`sprintboard.yaml` içinde ortama özel değerler:

- **BuildConfig → `ref`**: derlenecek Git dalı (şu an `feature/oracle-db`).
- **BuildConfig → `buildArgs`**: temel imaj adreslerindeki namespace (`vibe-api-nt-dev`). Farklı namespace'e kurulursa üç adreste de değiştirin.
- **ConfigMap `sprintboard-config` → `HTTPS_PROXY` / `NO_PROXY`**: küme proxy'si (`10.86.75.80:8080`). Slack proxy üzerinden gider; `NO_PROXY` içindeki adreslere (ör. `.vodafone.local`) doğrudan gidilir. Oracle bağlantısı proxy'den etkilenmez.

### İlk kurulum

1. Değişiklikleri GitHub'a gönderin (BuildConfig kodu GitHub'dan çeker).
2. Konsolda doğru projeyi (`vibe-api-nt-dev`) seçin.
3. **Secret**: **+ (Import YAML)** ekranına `secret.example.yaml` içeriğini yapıştırın, değerleri doldurup **Create** deyin.
   - `SPRINTBOARD_DB_URL`, `SPRINTBOARD_DB_USER`, `SPRINTBOARD_DB_PASSWORD`: Oracle bağlantısı.
   - `SPRINTBOARD_SLACK_ENCRYPTION_KEY`, `SPRINTBOARD_JIRA_ENCRYPTION_KEY`: zorunlu. Önceki kurulumdaki `service/data/slack-token.key` ve `service/data/jira-token.key` dosyalarının içeriğidir. Yeni kurulumda her biri için yeni bir anahtar üretin:

     ```powershell
     $b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
     ```

     Boş bırakılırsa pod her yeniden başladığında kayıtlı Slack/Jira/Confluence tokenları açılamaz.
4. **Uygulama**: **+ (Import YAML)** ekranına `sprintboard.yaml` içeriğinin tamamını yapıştırıp **Create** deyin.
5. **Builds → ImageStreams** altında `ubi9-nodejs-20`, `ubi9-openjdk-21`, `ubi9-openjdk-21-runtime` için `latest` etiketinin hatasız içe aktarıldığını kontrol edin.
6. İlk derleme kendiliğinden başlar (**Builds → Builds → sprintboard-1 → Logs**). Temel imajlar içe aktarılmadan başladıysa hata verir; o zaman **BuildConfig sprintboard → Actions → Start build** ile yeniden başlatın. Derleme 10-15 dk sürebilir ve `Push successful` ile biter.
7. Derleme bitince Deployment yeni imajla kendiliğinden açılır. İlk açılış 1-2 dk sürer. Pod logunda `Started SprintBoardApplication` satırını görün.
8. Adres: **Networking → Routes → sprintboard → Location**.
9. Aynı Oracle'a bağlı yerel bir SprintBoard varsa kapatın (aşağıdaki "Tek kopya" notu).

### Kod güncellemesi

1. Değişiklikleri GitHub'a gönderin.
2. **Builds → BuildConfigs → sprintboard → Actions → Start build**. İmaj kendiliğinden yeniden derlenmez.
3. `Push successful` sonrası pod kendiliğinden yenilenir (`Recreate`: eski pod kapanır, yenisi açılır; birkaç dakika kesinti olur).

`sprintboard.yaml` değişirse Import YAML var olan kaynakları güncellemez ("already exists" der). Değişikliği ilgili kaynağın **YAML** sekmesinde elle yapın ya da kaynağı silip yeniden içe aktarın. ConfigMap veya Secret değişikliği için pod'u yeniden başlatın (**Deployment → Actions → Restart rollout**).

### Notlar

- **Tek kopya**: `replicas: 1` değiştirilmemelidir. Slack bağlantısı, Jira işleyicisi, zamanlanmış işler ve sayfa önbelleği tek yazıcı varsayar. Aynı veritabanına başka bir örnek (ör. yerel bilgisayar) bağlanırsa Slack mesajları iki kez işlenir ve önbellek diğer örneğin değişikliklerini görmez.
- **Kaynak sınırları**: namespace'in varsayılan CPU sınırı (300m) derlemeye yetmediği için BuildConfig ve Deployment'ta sınırlar açıkça yazılıdır.
- **Route zaman aşımı** 300 sn'dir. Raporlar uzak Oracle'da ilk açılışta uzun sürebilir; sonraki açılışlar önbellekten gelir.
- **Sertifikalar**: Jira/Confluence için kurumsal kök sertifika, OpenShift'in güvenilen CA paketinden (`sprintboard-trusted-ca`) okunur.
- **Paket depoları**: küme npm'e doğrudan, Maven Central'a proxy ile erişir. Erişim yoksa BuildConfig `buildArgs` altına `NPM_REGISTRY` ve `MAVEN_MIRROR_URL` ile kurum içi depo adresleri eklenir.

### Sorun giderme

| Belirti | Neden / çözüm |
| --- | --- |
| Build pod oluşmuyor: `requests ... must be less than or equal to cpu limit` | BuildConfig'te `resources.limits.cpu` eksik; dosyadaki değerleri kullanın. |
| Build `Copying blob ...` satırında kalıyor | Temel imaj internetten çekiliyor. `buildArgs` iç registry adreslerini gösteriyor mu ve ImageStream'ler hatasız mı kontrol edin. |
| Maven: `Network is unreachable` | Küme proxy'si derlemeye verilmiyor; Dockerfile `maven-settings.sh` ile `HTTPS_PROXY` değerini kullanır. |
| Sayfa `Application is not available` / 504 | Pod hazır değil ya da istek Route süresini aştı; pod logundaki `took ... ms` satırlarına bakın. |
| `Slack'e bağlanılamadı` | `HTTPS_PROXY` değerini kontrol edin. |
| `Jira/Confluence sunucusuna bağlantı kurulamadı (zaman aşımı)` | Pod bu sunucuya doğrudan erişemiyor. Pod **Terminal** sekmesinde `curl -sS -m 15 -o /dev/null -w '%{http_code}\n' https://itjira.vodafone.local` ve aynısını `-x http://10.86.75.80:8080` ile deneyin. Yalnız proxy ile çalışıyorsa `NO_PROXY` içinden `.vodafone.local` çıkarılıp pod yeniden başlatılır; ikisi de çalışmıyorsa ağ erişimi istenir. |
| `şifreleme anahtarı bulunamadı` / tokenlar açılamıyor | Secret'taki `*_ENCRYPTION_KEY` değerleri boş ya da önceki kurulumdakiyle aynı değil. |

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
Dockerfile, deploy/                OpenShift imajı ve kurulum dosyaları
```

## Güvenlik notları

- `service/data/`, `backups/`, `*.key` dosyaları ve yedekler Git'e gönderilmez (`.gitignore`). Bunları silmeyin; yalnız yetkili kişilerin erişebileceği yerde tutun.
- Yedek ZIP ve JSON dosyaları şifreli değildir; kişisel veri içerir.
- Aynı veritabanına veya aynı Slack uygulamasına bağlı iki uygulama örneğini aynı anda açık bırakmayın.
- Ağdan erişime açılacaksa HTTPS ve erişim kısıtlaması ayrıca sağlanmalıdır.
