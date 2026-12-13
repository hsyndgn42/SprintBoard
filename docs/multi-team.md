# Çoklu ekip (multi-team) tasarımı

Durum: Taslak, inceleme bekliyor · Branch: `feature/multi-team`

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
| Model | Tek uygulama, tek veritabanı; ekibe ait verilerde `team_id` kolonu |
| Kullanıcı | Her kullanıcı tek bir ekibe bağlı. İki ekipte çalışan kişiye iki ayrı kullanıcı verilir (ör. `ali.vibe`, `ali.payment`). Kullanıcı adı sistem genelinde tekil kalır. |
| Ekip üyesi (`member`) | Ekibe ait. Aynı kişi iki ekipte iki ayrı üye olarak tanımlanır; kapasite, izin, mesai her ekipte ayrı tutulur. |
| Roller | `SUPER_ADMIN` (tüm ekipler, ekip ve PO yönetimi), `ADMIN` = ekibin PO’su (bugünkü admin yetkileri, yalnız kendi ekibinde), `USER`, `TEST` (bugünkü gibi, yalnız kendi ekibinde) |
| Entegrasyon ayarları | Tamamı ekip bazında: Jira adresi/tokenı/projesi/board’u, Slack tokenları/kanalları, Confluence adresi/tokenı/sayfaları |
| Ekip seçimi | Normal kullanıcı için ekip girişte belli olur, ekip seçici görmez. Süper admin üst bardan ekip seçer; seçim oturumda (sunucu tarafında) tutulur. Ekip, istemciden gelen bir parametreyle değiştirilemez. |
| API adresleri | Değişmez (`/api/sprints` vb.). Ekip, URL’den değil oturumdan gelir. |

Değerlendirilen diğer seçenekler:

- Her ekip için ayrı kurulum: kod değişikliği gerektirmez ama süper admin tek yerden göremez; her sürüm N kez kurulur.
- Ekip başına ayrı veritabanı şeması: izolasyon güçlü ama Flyway her şemada ayrı yönetilir, Oracle’da şema açma yetkisi ve ekipler arası rapor zorlaşır.

## 4. Veri modeli

### 4.1 Yeni tablolar

```
team(id, code, name, active, created_at, created_by)
  code: kısa ve tekil (ör. VIBE, PAYMENT, NEXT)
```

`app_user`'a `team_id` eklenir (süper admin için NULL). Rol listesine `SUPER_ADMIN` eklenir.

### 4.2 Hangi tablo nasıl ekibe bağlanır

**Kök tablolara doğrudan `team_id` eklenir** (NOT NULL, `team` FK, indeksli):

| Alan | Tablolar |
|---|---|
| Planlama | `sprint`, `backlog_item`, `roadmap_item`, `bau_template`, `backlog_request`, `retro_action` |
| Kişiler | `member` |
| Gelen kutuları | `jira_defect_inbox`, `slack_inbox`, `slack_backlog_inbox`, `slack_overtime_inbox`, `slack_history_job`, `slack_history_checkpoint`, `slack_digest_run`, `slack_weekly_run` |
| Ayarlar | `task_subtype`, `product_setting` |
| Kayıt | `audit_event` (NULL olabilir: sistem/süper admin işlemleri) |

**Tek satırlık ayar tabloları ekip başına bir satır olur** (`id=1` yerine anahtar `team_id`):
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

**Ortak kalanlar**: `login_throttle`; `non_working_day` içinde `member_id IS NULL` olan resmi tatiller (süper admin yönetir). Kişiye özel izin günleri üyenin ekibine aittir.

Sık sorgulanan alt tablolarda (ör. `sprint_task`) performans gerekirse `team_id` sonradan kopyalanabilir; ilk aşamada yapılmaz.

### 4.3 Tekil kuralların değişmesi

| Bugün | Yeni |
|---|---|
| `sprint(number)` | `sprint(team_id, number)` |
| `jira_defect_inbox(jira_key)` | `jira_defect_inbox(team_id, jira_key)` |
| `task_subtype(category, code)`, `(category, label)` | başına `team_id` eklenir |
| `product_setting(key)` | `product_setting(team_id, key)` |
| `app_user(username)` | değişmez (sistem genelinde tekil) |

### 4.4 Geçiş (migration)

1. `team` tablosu oluşturulur, `DEFAULT` kodlu “Varsayılan ekip” eklenir.
2. Yeni `team_id` kolonları önce NULL’a izin verecek şekilde eklenir, bütün mevcut satırlar varsayılan ekibe bağlanır, sonra NOT NULL yapılır.
3. Tek satırlık ayarların `id=1` satırı varsayılan ekibin satırı olur.
4. Mevcut `ADMIN`, `USER`, `TEST` kullanıcıları varsayılan ekibe bağlanır. Belirlenen bir hesap (ilk kurulum admini) `SUPER_ADMIN` yapılır.
5. H2 (`db/migration`) ve Oracle (`db/oracle`) için ayrı migration yazılır.

Kullanıcı açısından geçişten sonra hiçbir şey değişmez; ikinci ekip açılana kadar uygulama bugünkü gibi çalışır.

## 5. Uygulama katmanı

### 5.1 Ekip bağlamı

- Her istekte ekip, oturumdaki kullanıcıdan belirlenir ve istek boyunca bir `TeamContext` içinde tutulur. Süper admin için oturumda seçili ekip kullanılır.
- Servisler ekibi parametre olarak almaz, `TeamContext.current()` ile okur. Ekip belirlenemiyorsa istek reddedilir (sessizce bütün veriyi döndürmek yerine hata).
- Listeleme sorguları `WHERE team_id = ?` ile süzülür.
- Kimlikle gelen işlemler (`/api/tasks/{id}` gibi) önce kaydın ekibini kök tablo üzerinden doğrular; başka ekibin kaydıysa 404 döner (kaydın varlığı da sızdırılmaz).
- Yeni kayıtlar ekibi `TeamContext`’ten alır; istemciden gelen `teamId` yok sayılır.

### 5.2 Arka plan işleri

Jira (PBI, alt görev, sprint, defect çekme), worklog, Slack geçmiş taraması, digest ve weekly işçileri her turda aktif ekipleri sırayla dolaşır ve her ekip için `TeamContext`’i açıkça ayarlar. Bir ekibin hatası diğerlerini durdurmaz.

Slack socket bağlantısı ekip başına ayrı tutulur (her ekibin kendi bot/app tokenı olabileceği için). Bellekteki tek kopya durumlar (`SlackPreviewService`, `JiraDefectIntakeService` son çalışma bilgisi, worklog önbellekleri) ekip anahtarlı hale getirilir.

### 5.3 Yetki

| İşlem | SUPER_ADMIN | ADMIN (PO) | USER | TEST |
|---|---|---|---|---|
| Ekip açma/kapatma, PO tanımlama | ✓ | – | – | – |
| Resmi tatil yönetimi | ✓ | – | – | – |
| Ekip seçme | ✓ | – | – | – |
| Ekip içi yönetim (bugünkü admin işleri, ekip kullanıcıları dahil) | seçili ekipte ✓ | kendi ekibinde ✓ | – | – |
| Ekip verilerini görme | seçili ekipte ✓ | kendi ekibi | kendi ekibi | kendi ekibi (bugünkü kısıtlarla) |

PO yalnız kendi ekibine kullanıcı açabilir ve hiçbir kullanıcıyı `SUPER_ADMIN` yapamaz.

### 5.4 Yedekleme

- Süper admin: bütün sistemin yedeği (bugünkü JSON yedeği, ekip bilgileriyle).
- PO: yalnız kendi ekibinin yedeği; geri yükleme yalnız kendi ekibinin verisini değiştirir.

Ekip yedeğinin geri yüklenmesi, mevcut yedek formatında değişiklik gerektirdiği için 1. aşamada yalnız süper admine açık kalabilir (karar bekliyor, bkz. 9).

## 6. Arayüz

- Süper admin için **Ekipler** sayfası: ekip listesi, yeni ekip, ekibi pasife alma, ekibe PO kullanıcısı açma.
- Süper admin için üst barda ekip seçici; seçili ekip adı her zaman görünür.
- Diğer kullanıcılar için üst barda yalnız ekip adı görünür.
- Yeni ekip açılınca: boş backlog/sprint, varsayılan alt tür kataloğunun kopyası, varsayılan çalışma takvimi, kapalı entegrasyonlar.

## 7. Güvenlik ve test

- **İki ekipli entegrasyon testleri**: A ekibinin kullanıcıları B ekibinin sprint, backlog, roadmap, üye, izin, mesai, retro, gelen kutusu ve ayarlarını listeleyemez, açamaz, değiştiremez; kimlikle istendiğinde 404 alır.
- **SQL tarama testi**: kök tablolara giden SQL’lerde `team_id` geçtiğini kontrol eden, bilinçli istisnaların listede tutulduğu bir test. Yeni yazılan sorgunun filtreyi unutmasını derleme aşamasında yakalar.
- Arka plan işleri için: iki ekipli kurulumda her ekibin işi kendi ayarıyla yaptığını doğrulayan testler.
- Mevcut 324 test varsayılan ekip üzerinde değişmeden geçmeli.

## 8. Aşamalar

| Aşama | İçerik | Entegrasyonlar |
|---|---|---|
| 1. Çekirdek | `team` tablosu, roller, `TeamContext`, migration, bütün ekip verilerinin süzülmesi, Ekipler sayfası, ekip seçici, iki ekipli testler | Kapalı (lokal test) |
| 2. Entegrasyonlar | Ayarların ekip bazına taşınması, işçilerin ekip döngüsü, ekip başına Slack bağlantısı | Ekip bazında açık |
| 3. Raporlar | Süper admin için ekipler arası özet | – |

### Lokal test ortamı (1. aşama)

Canlıdan bağımsız, ayrı port ve ayrı H2 dosyasıyla; Jira ve Slack işçileri kapalı:

```powershell
$env:SPRINTBOARD_PORT = "4190"
$env:SPRINTBOARD_DB_PATH = "$env:USERPROFILE\sprintboard-multiteam\sprintboard"
java -jar target\sprintboard-service-0.1.0.jar `
  --sprintboard.jira.worker-enabled=false `
  --sprintboard.slack.worker-enabled=false `
  --sprintboard.slack.digest.scheduler-enabled=false
```

Adres: `http://localhost:4190`. Confluence yalnız düğmeyle çalıştığı ve bu veritabanında ayarı olmadığı için kapalı kalır.

## 9. Açık sorular

1. Süper admin hangi hesap olacak; mevcut admin hesabı mı, yoksa yeni bir hesap mı?
2. PO kendi ekibinin yedeğini alıp geri yükleyebilmeli mi, yoksa yedekleme yalnız süper adminde mi kalsın?
3. Resmi tatiller ortak mı kalsın (önerilen), yoksa her ekip kendi tatil listesini mi tutsun?
4. Ekip kapatıldığında verisi ne olacak: yalnız pasife alınıp gizlensin (önerilen) mi, silinebilsin mi?
5. Alt tür kataloğu ekip bazında kopya mı olsun (önerilen), yoksa süper adminin yönettiği ortak bir liste mi?
