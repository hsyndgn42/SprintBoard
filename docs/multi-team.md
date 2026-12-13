# Çoklu ekip (multi-team) tasarımı

Durum: Kararlar alındı, 1. aşamaya hazır · Branch: `feature/multi-team`

## 1. Amaç

SprintBoard bugün tek ekip için çalışıyor. Hedef, aynı kurulumda birden çok ekibin (ör. VIBE, PAYMENT, NEXT) birbirinden habersiz çalışabilmesi:

- Her ekip kendi sprintlerini, backlog’unu, roadmap’ini, üyelerini, raporlarını ve entegrasyon ayarlarını görür.
- Her ekibi kendi PO’su yönetir.
- Süper admin ekip açar, PO tanımlar ve bütün ekipleri görebilir.

Kapsam dışı (sonraki aşama): ekipler arası toplu rapor/portföy görünümü.

## 2. Bugünkü durum

- Yaklaşık 60 tablonun hiçbirinde ekip kavramı yok. Backend ~100 sınıf, SQL’ler `JdbcTemplate` ile elle yazılmış.
- Ayar tabloları tek satır (`WHERE id=1`): `jira_config`, `slack_config`, `slack_digest_config`, `slack_weekly_config`, `confluence_config`, `confluence_backlog_publish`, `retro_board`.
- Sistem genelinde tekil kurallar: `sprint.number`, `jira_defect_inbox.jira_key`, `task_subtype(category, code)` ve `(category, label)`.
- Roller: `ADMIN`, `USER`, `TEST`; hepsi bütün veriyi kapsar.
- Bellekte tek kopya tutulan durumlar var (ör. Slack socket bağlantısı `SlackPreviewService`, defect çekme durumu `JiraDefectIntakeService`).

## 3. Kararlar

| Konu | Karar |
|---|---|
| Model | Tek uygulama, tek veritabanı; ekibe ait verilerde `tenant_id` kolonu |
| Kolon adı | `tenant_id`: Slack tablolarında `team_id` zaten Slack çalışma alanını tuttuğu için karışmasın diye |
| Kullanıcı | Her kullanıcı tek bir ekibe bağlı. İki ekipte çalışan kişiye iki ayrı kullanıcı verilir (ör. `ali.vibe`, `ali.payment`). Kullanıcı adı sistem genelinde tekil kalır. |
| Ekip üyesi (`member`) | Ekibe ait. Aynı kişi iki ekipte iki ayrı üye olarak tanımlanır; kapasite, izin, mesai her ekipte ayrı tutulur. |
| Roller | `SUPER_ADMIN` (tüm ekipler, ekip ve PO yönetimi), `ADMIN` = ekibin PO’su (bugünkü admin yetkileri, yalnız kendi ekibinde), `USER`, `TEST` (bugünkü gibi, yalnız kendi ekibinde) |
| Entegrasyon ayarları | Tamamı ekip bazında: Jira adresi/tokenı/projesi/board’u, Slack tokenları/kanalları, Confluence adresi/tokenı/sayfaları |
| Ekip seçimi | Normal kullanıcı için ekip girişte belli olur, ekip seçici görmez. Süper admin üst bardan ekip seçer; seçim oturumda (sunucu tarafında) tutulur. Ekip, istemciden gelen bir parametreyle değiştirilemez. |
| API adresleri | Değişmez (`/api/sprints` vb.). Ekip, URL’den değil oturumdan gelir. |
| Süper admin hesabı | Kullanıcı adı `admin`. İlk girişte şifre değiştirmek zorunlu (bkz. 5.4). `admin` adı ekip kullanıcılarına ve PO’lara verilemez. |
| Ekip yedeği | PO kendi ekibinin yedeğini alır ve geri yükler. |
| Çalışılmayan günler | Resmi tatiller ortak (süper admin yönetir). Ekipler kendilerine ait ek çalışılmayan gün girebilir. |
| Ekibi kapatma | Ekip pasife alınır; verisi silinmez, kullanıcıları giriş yapamaz. Süper admin yeniden aktif edebilir. |
| Ortak tanımlar | Alt tür kataloğu gibi tanımlar ortaktır ve yalnız süper admin tarafından yönetilir. |

Değerlendirilen diğer seçenekler:

- Her ekip için ayrı kurulum: kod değişikliği gerektirmez ama süper admin tek yerden göremez; her sürüm N kez kurulur.
- Ekip başına ayrı veritabanı şeması: izolasyon güçlü ama Flyway her şemada ayrı yönetilir, Oracle’da şema açma yetkisi ve ekipler arası rapor zorlaşır.

## 4. Veri modeli

### 4.1 Yeni tablolar

```
team(id, code, name, active, created_at, created_by)
  code: kısa ve tekil (ör. VIBE, PAYMENT, NEXT)
```

`app_user`'a `tenant_id` eklenir (süper admin için NULL). Rol listesine `SUPER_ADMIN` eklenir.

### 4.2 Hangi tablo nasıl ekibe bağlanır

**Kök tablolara doğrudan `tenant_id` eklenir** (NOT NULL, `team` FK, indeksli):

| Alan | Tablolar |
|---|---|
| Planlama | `sprint`, `backlog_item`, `roadmap_item`, `bau_template`, `backlog_request`, `retro_action` |
| Kişiler | `member` |
| Gelen kutuları | `jira_defect_inbox`, `slack_inbox`, `slack_backlog_inbox`, `slack_overtime_inbox`, `slack_history_job`, `slack_history_checkpoint`, `slack_digest_run`, `slack_weekly_run` |
| Ayarlar | `product_setting` (çalışma takvimi vb.) |
| Kayıt | `audit_event` (NULL olabilir: sistem/süper admin işlemleri) |

**Tek satırlık ayar tabloları ekip başına bir satır olur** (`id=1` yerine anahtar `tenant_id`):
`jira_config`, `slack_config`, `slack_digest_config`, `slack_weekly_config`, `confluence_config`, `confluence_backlog_publish`, `retro_board`.

**Alt tablolar ekibi ebeveyninden alır** (kolon eklenmez; erişim ebeveyn üzerinden doğrulanır):

| Ebeveyn | Alt tablolar |
|---|---|
| `sprint` | `sprint_task`, `sprint_closure`, `sprint_flow`, `sprint_member_allocation`, `sprint_member_policy`, `sprint_member_presence`, `sprint_retro`, `sprint_review_note`, `sprint_scope_event`, `overtime_snapshot`, `confluence_page_link`, `jira_sprint_issue`, `worklog_entry` |
| `sprint_task` | `assignment`, `task_activity`, `task_blocker`, `jira_task_sync`, `jira_subtask_link` |
| `backlog_item` | `defect_detail`, `defect_reserve_link`, `backlog_dependency` (iki uç aynı ekipte olmalı) |
| `member` | `member_capacity_policy`, `member_participation`, `member_photo`, `leave_record`, `leave_request`, `overtime_entry`, `overtime_request`, `overtime_plan_link`, `slack_member_link` |
| `app_user` | `user_jira_token` |
| Çeşitli | `jira_issue_link` (yerel kaydın ekibinden) , `slack_receipt_reaction` (kaynak mesajın ekibinden) |

**Ortak kalanlar** (yalnız süper admin değiştirir): `task_subtype` (alt tür kataloğu), `login_throttle`.

**`non_working_day`** üç tür kayıt tutar; `tenant_id` kolonu NULL olabilir:

| `tenant_id` | `member_id` | Anlamı | Kim yönetir |
|---|---|---|---|
| NULL | NULL | Resmi tatil, bütün ekipler için | Süper admin |
| dolu | NULL | Ekibe özel çalışılmayan gün | Ekibin PO’su |
| dolu | dolu | Kişiye özel gün | Ekibin PO’su |

Bir ekibin çalışılmayan günleri = resmi tatiller + o ekibin günleri.

Sık sorgulanan alt tablolarda (ör. `sprint_task`) performans gerekirse `tenant_id` sonradan kopyalanabilir; ilk aşamada yapılmaz.

### 4.3 Tekil kuralların değişmesi

| Bugün | Yeni |
|---|---|
| `sprint(number)` | `sprint(tenant_id, number)` |
| `jira_defect_inbox(jira_key)` | `jira_defect_inbox(tenant_id, jira_key)` |
| `product_setting(key)` | `product_setting(tenant_id, key)` |
| `app_user(username)` | değişmez (sistem genelinde tekil); `admin` adı süper admine ayrılmıştır |

### 4.4 Geçiş (migration)

1. `team` tablosu oluşturulur, `DEFAULT` kodlu “Varsayılan ekip” eklenir.
2. Yeni `tenant_id` kolonları önce NULL’a izin verecek şekilde eklenir, bütün mevcut satırlar varsayılan ekibe bağlanır, sonra NOT NULL yapılır.
3. Tek satırlık ayarların `id=1` satırı varsayılan ekibin satırı olur.
4. Kullanıcılar:
   - `admin` adlı kullanıcı varsa `SUPER_ADMIN` yapılır, ekipten ayrılır ve **mevcut şifresi korunur** (canlıdaki şifre `admin`’e döndürülmez).
   - `admin` yoksa `admin` / `admin` ile süper admin oluşturulur ve şifre değiştirme zorunlu işaretlenir.
   - Diğer bütün kullanıcılar rolleri korunarak varsayılan ekibe bağlanır; mevcut `ADMIN`’ler varsayılan ekibin PO’su olur.
   - Canlıda tek admin `admin` ise varsayılan ekibin PO’su kalmaz; süper admin geçişten sonra bir PO kullanıcısı açar.
5. `non_working_day` kayıtları: kişiye özel olanlar varsayılan ekibe bağlanır, resmi tatiller ortak kalır.
6. H2 (`db/migration`) ve Oracle (`db/oracle`) için ayrı migration yazılır.

Kullanıcı açısından geçişten sonra hiçbir şey değişmez; ikinci ekip açılana kadar uygulama bugünkü gibi çalışır.

## 5. Uygulama katmanı

### 5.1 Ekip bağlamı

- Her istekte ekip, oturumdaki kullanıcıdan belirlenir ve istek boyunca bir `TeamContext` içinde tutulur. Süper admin için oturumda seçili ekip kullanılır.
- Servisler ekibi parametre olarak almaz, `TeamContext.current()` ile okur. Ekip belirlenemiyorsa istek reddedilir (sessizce bütün veriyi döndürmek yerine hata).
- Listeleme sorguları `WHERE tenant_id = ?` ile süzülür.
- Kimlikle gelen işlemler (`/api/tasks/{id}` gibi) önce kaydın ekibini kök tablo üzerinden doğrular; başka ekibin kaydıysa 404 döner (kaydın varlığı da sızdırılmaz).
- Yeni kayıtlar ekibi `TeamContext`’ten alır; istemciden gelen `teamId` yok sayılır.

### 5.2 Arka plan işleri

Jira (PBI, alt görev, sprint, defect çekme), worklog, Slack geçmiş taraması, digest ve weekly işçileri her turda aktif ekipleri sırayla dolaşır ve her ekip için `TeamContext`’i açıkça ayarlar. Bir ekibin hatası diğerlerini durdurmaz.

Slack socket bağlantısı ekip başına ayrı tutulur (her ekibin kendi bot/app tokenı olabileceği için). Bellekteki tek kopya durumlar (`SlackPreviewService`, `JiraDefectIntakeService` son çalışma bilgisi, worklog önbellekleri) ekip anahtarlı hale getirilir.

### 5.3 Yetki

| İşlem | SUPER_ADMIN | ADMIN (PO) | USER | TEST |
|---|---|---|---|---|
| Ekip açma/kapatma, PO tanımlama | ✓ | – | – | – |
| Resmi tatil ve ortak tanımlar (alt tür kataloğu) | ✓ | – | – | – |
| Ekibe özel çalışılmayan gün | seçili ekipte ✓ | kendi ekibinde ✓ | – | – |
| Ekip yedeği alma / geri yükleme | seçili ekipte ✓ | kendi ekibinde ✓ | – | – |
| Bütün sistemin yedeği | ✓ | – | – | – |
| Ekip seçme | ✓ | – | – | – |
| Ekip içi yönetim (bugünkü admin işleri, ekip kullanıcıları dahil) | seçili ekipte ✓ | kendi ekibinde ✓ | – | – |
| Ekip verilerini görme | seçili ekipte ✓ | kendi ekibi | kendi ekibi | kendi ekibi (bugünkü kısıtlarla) |

PO yalnız kendi ekibine kullanıcı açabilir ve hiçbir kullanıcıyı `SUPER_ADMIN` yapamaz. Pasif ekibin kullanıcıları giriş yapamaz; açık oturumları bir sonraki istekte kapanır.

### 5.4 Süper admin hesabı

- Kullanıcı adı `admin`; boş kurulumda başlangıç şifresi `admin`.
- Hesapta “şifre değiştirmek zorunlu” işareti tutulur. İşaret varken giriş yapılabilir ama şifre değiştirme dışındaki bütün API istekleri reddedilir; arayüz doğrudan şifre değiştirme ekranını açar. Yeni şifre mevcut kurala uyar (en az 12 karakter).
- `admin` adı ayrılmıştır: PO veya ekip kullanıcısı bu adla (büyük/küçük harf farkı gözetmeden) açılamaz, başka bir kullanıcı bu ada çevrilemez, süper admin silinemez veya ekibe bağlanamaz.
- Bugünkü ilk kurulum ekranı (`/api/auth/setup`) kaldırılır; ilk giriş `admin` / `admin` ile yapılır.

### 5.5 Yedekleme

- Süper admin: bütün sistemin yedeği ve geri yüklemesi (bugünkü JSON yedeği, ekip bilgileriyle).
- PO: yalnız kendi ekibinin yedeğini alır ve geri yükler. Ekip yedeği ekibin bütün kayıtlarını (sprint, backlog, roadmap, üyeler, izin, mesai, retro, gelen kutuları, ekip ayarları, ekibe özel çalışılmayan günler) içerir; ortak tanımları ve diğer ekipleri içermez.
- Ekip yedeğini geri yükleme yalnız o ekibin verisini değiştirir; başka ekibin yedeği bir ekibe yüklenemez (yedekteki ekip kodu doğrulanır). Yedekte ortak tanımlarda bulunmayan bir alt tür varsa yalnız o kod eklenir; mevcut ortak tanımlar değiştirilmez. Ekip kodu olmayan eski (0.1.x) yedekler hangi ekipteyseniz ona yüklenir.
- Ekip ayarlarındaki tokenlar yedekte de bugünkü gibi şifreli kalır.

## 6. Arayüz

- Süper admin için **Ekipler** sayfası: ekip listesi, yeni ekip, ekibi pasife alma/yeniden açma, ekibe PO kullanıcısı açma.
- Süper admin için **Ortak tanımlar**: resmi tatiller ve alt tür kataloğu.
- Süper admin için üst barda ekip seçici; seçili ekip adı her zaman görünür.
- Diğer kullanıcılar için üst barda yalnız ekip adı görünür.
- Yeni ekip açılınca: boş backlog/sprint, varsayılan çalışma takvimi, kapalı entegrasyonlar.

## 7. Güvenlik ve test

- **İki ekipli entegrasyon testleri**: A ekibinin kullanıcıları B ekibinin sprint, backlog, roadmap, üye, izin, mesai, retro, gelen kutusu ve ayarlarını listeleyemez, açamaz, değiştiremez; kimlikle istendiğinde 404 alır.
- **SQL tarama testi**: kök tablolara giden SQL’lerde `tenant_id` geçtiğini kontrol eden, bilinçli istisnaların listede tutulduğu bir test. Yeni yazılan sorgunun filtreyi unutmasını derleme aşamasında yakalar.
- Arka plan işleri için: iki ekipli kurulumda her ekibin işi kendi ayarıyla yaptığını doğrulayan testler.
- Mevcut 324 test varsayılan ekip üzerinde değişmeden geçmeli.
- Süper admin: `admin` / `admin` ile girişte şifre değiştirmeden başka API’ye erişilemediği; `admin` adının (büyük/küçük harf farkı gözetmeden) başka kullanıcıya verilemediği; canlıdaki mevcut `admin` şifresinin geçişte değişmediği.
- Ekip yedeği: A ekibinin yedeği B ekibine yüklenemez; geri yükleme yalnız kendi ekibini değiştirir, diğer ekiplerin ve ortak tanımların verisi aynı kalır.

## 8. Aşamalar

| Aşama | İçerik | Entegrasyonlar |
|---|---|---|
| 1. Çekirdek | `team` tablosu, roller, süper admin hesabı ve zorunlu şifre değişikliği, `TeamContext`, migration, bütün ekip verilerinin süzülmesi, ekibe özel çalışılmayan günler, Ekipler ve Ortak tanımlar sayfaları, ekip seçici, ekip yedeği, iki ekipli testler | Kapalı (lokal test) |
| 2. Entegrasyonlar | Ayarların ekip bazına taşınması, işçilerin ekip döngüsü, ekip başına Slack bağlantısı | Ekip bazında açık |
| 3. Raporlar | Süper admin için ekipler arası özet | – |

### Lokal test ortamı (1. aşama)

Canlıdan bağımsız, ayrı port ve ayrı H2 dosyasıyla; Jira ve Slack işçileri kapalı:

```powershell
$env:SPRINTBOARD_PORT = "4190"
$env:SPRINTBOARD_DB_PATH = "$env:USERPROFILE\sprintboard-multiteam\sprintboard"
java -jar target\sprintboard-service-0.2.0.jar `
  --sprintboard.jira.worker-enabled=false `
  --sprintboard.slack.worker-enabled=false `
  --sprintboard.slack.digest.scheduler-enabled=false
```

Adres: `http://localhost:4190`. Confluence yalnız düğmeyle çalıştığı ve bu veritabanında ayarı olmadığı için kapalı kalır.

## 9. Alınan kararlar (14.12.2026)

1. Süper admin `admin` / `admin`; ilk girişte şifre değiştirilir. `admin` adı ekip kullanıcılarına ve PO’lara verilemez.
2. PO kendi ekibinin yedeğini alır ve geri yükler.
3. Resmi tatiller ortaktır; ekipler kendilerine ait çalışılmayan gün girebilir.
4. Ekip pasife alınır, verisi kalır.
5. Alt tür kataloğu gibi tanımlar ortaktır ve süper admin tarafından yönetilir.
