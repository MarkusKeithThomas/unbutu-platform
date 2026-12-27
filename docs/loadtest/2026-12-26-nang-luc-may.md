# Năng lực tối đa của máy `unbutu` – số đo, cách tính, mục tiêu (2026-12-26)

Câu hỏi: với đúng chiếc laptop này, hệ thống phục vụ được tối đa bao nhiêu? Các bước để tăng: `docs/tasks/capacity.md`.
Ký hiệu: **[đo]** = đo trên máy / lấy từ `loadtest_db.runs`; **[nguồn]** = tài liệu chính thức (cuối file); **[ước tính]** = suy luận của
Claude từ số đo, **chưa kiểm chứng** – chỉ thay bằng số thật sau khi đo lại.

## 1. Kết luận
| Mốc | Xem sự kiện (`browse`) | Mua vé đủ luồng (`purchase`) | Loại số |
|---|---|---|---|
| Trước CAP-5/7 (`c76abdd`), đo trong server | 500 rps | 20 lượt/giây | [đo] 26/12 |
| **Hiện tại, đo trong server** | **1.500 rps** (chưa thử cao hơn; 26/12) | **25 lượt/giây** khi JVM đã nóng (3 lượt đo, sát ngưỡng); nên lập kế hoạch với **20** | [đo] 26–27/12, §9, §11 |
| **Hiện tại, đo từ Mac qua HTTPS/tailnet** | **300 rps** chắc chắn; 400–500 lúc đạt lúc không | – | [đo] 27/12, §9 |
| Sau deploy, chưa xử lý lượt mua nào (JVM nguội) | – | **4–10 lượt/giây** | [đo] 26–27/12, §9, §11 |
| Sau CAP-9 (CDN) | biên trả lời, máy gần như không nhận thêm tải đọc | như hiện tại (ghi không cache được) | [ước tính] |

**Mua vé: giới hạn là CPU** (0–4% rảnh ở bậc cao nhất), không phải RAM, ổ đĩa, Postgres hay Redis. **Xem sự kiện: giới hạn là đường vào**
(tailnet/Wi-Fi), vì máy còn 54% CPU rảnh khi đo từ ngoài.

## 2. Máy [đo 2026-12-26]
| Mục | Giá trị | Ý nghĩa |
|---|---|---|
| CPU | i5-5200U, 2 nhân / 4 luồng, tối đa 2,7 GHz (PassMark ≈ 2.500 [nguồn 1]) | giới hạn số 1 |
| RAM | 11,6 GiB, dùng 6,6–7,0, còn ~5 available | đủ; pod giới hạn 512 MiB mới là chỗ chật |
| Ổ đĩa | SSD SATA 512 GB, SMART PASSED, trống 410 GB, `wa` ≈ 0% | không nghẽn |
| Mạng | **đang chạy Wi-Fi** 5 GHz; cổng LAN `enp8s0` DOWN (chưa cắm dây) | cắm dây trước khi đo từ máy khác |
| Nhiệt | 62–84 °C lúc deploy, bộ đếm throttle = 0 | theo dõi khi test dài |
| Nguồn | pin 0% → mất điện là tắt | cần UPS |
| Đồng hồ | `last` ghi lần boot này là 12/10 → giờ sai lúc bật, sau đó NTP sửa | [suy đoán] pin CMOS hỏng; JWT/TLS phụ thuộc giờ |

CPU lúc **không có khách**: idle 75% → nền tốn **~1,0 / 4 core** (ClickHouse 0,22 · k3s 0,13 · còn lại: 9 JVM, containerd, 2 collector, Argo CD).

## 3. Lịch sử load test [đo]
| Ngày | Kịch bản | Bậc cao nhất đạt | Bậc gãy |
|---|---|---|---|
| 22/11 (compose, có cache) | browse | 400 rps, p95 129 ms | 500 rps: p95 346 ms, nhưng chỉ có 1,3 giây tải (lỗi công cụ, §8) |
| 29/11 (k3s) | browse | 200 rps, p95 21 ms | 400 rps: đạt 374, p95 1.017 ms · 800 rps: đạt 324, p95 6,5 s, lỗi 2,9% |
| 22/11 | purchase | 10/s, p95 59 ms, có QR 2,7 s | 20/s: đạt 11–17/s, có QR 7–13 s |
| 29/11 | purchase | – | 50/s: đạt 1–6/s |

- Số ngày 29/11 **thấp giả**: ClickHouse lặp merge `metric_log`, tốn 1–2 core (đã sửa 02/12, #86). **Chưa đo lại sau khi sửa.**
- Vượt trần thì hệ thống **sụp** chứ không giữ mức: 800 rps cho ra ít hơn 400 rps, gateway bị liveness giết → cần chặn tải (CAP-6).

## 4. Cách tính [ước tính]
`rps tối đa = (4 core × 85% − CPU nền) ÷ CPU mỗi request`
- **browse**: lúc bão hoà ~3,6 core, trừ nền 1,0, chia ~400 rps → **~6,5 ms CPU/request** (gồm cả k6, OTel agent, ClickHouse).
  Đợt 1 bỏ k6 khỏi máy + lấy mẫu trace: ~3–4 ms → 2,4 ÷ 3–4 ms ≈ 600–800. Đợt 2 nền còn ~0,7, cache tại gateway: ~1,5–2,7 ms → 1.000–1.800.
- **purchase**: bão hoà 3,7 core, trong đó **SigNoz 1,4 core (38%)**, k6 ~0,2 → app ~2,1 core ÷ 14–17 lượt/s ≈ **125–150 ms CPU/lượt**.
  Đợt 1 ~120–140 ms → 15–20/s. Đợt 2 ~80–100 ms → 25–35/s.
- Quy đổi: nếu mỗi khách tạo 1 request/10 giây thì 400 rps ≈ 4.000 người xem cùng lúc (giả định, không phải số đo).

## 5. Chỗ lãng phí đã xác định
| Phát hiện | Bằng chứng |
|---|---|
| Trace 100% request | Không có `OTEL_TRACES_SAMPLER` trong chart/pod; mặc định của OTel là lấy hết [nguồn 2]. Docs khuyên lấy mẫu để giảm tải [nguồn 3] |
| Mỗi request ≥ 2 dòng log INFO | `AccessLogWebFilter` (gateway) + `AccessLogFilter` (service) |
| k6 chạy cùng máy | tranh tới 1 core; k6 khuyên máy bắn tải còn ≥ 20% CPU rảnh [nguồn 4] |
| Catalog sát trần RAM | OOMKilled 29/11 và lại 26/12 (xem §7); PR `pro-ticket-workload#26` (768 MiB) chưa merge |
| API có `Cache-Control: public` nhưng không có CDN | không thấy `vercel.json` trong repo; response đo qua Funnel không có header CDN nào. Funnel có giới hạn băng thông không chỉnh được [nguồn 5] |
| Chưa nén response | không có `server.compression` trong `application.yml` nào |

## 6. Công nghệ so với production ở công ty
| Lớp | Đang dùng | Production thường gặp | Đề xuất |
|---|---|---|---|
| Điều phối | k3s + Argo CD + Helm + ESO | EKS/GKE + Argo CD | giữ |
| Event / DB / cache | Redpanda · Postgres 17 · Redis | Kafka/MSK · Aurora/RDS · ElastiCache | giữ (cùng giao thức) |
| CDN | **chưa có** | CloudFront / Cloudflare | **thêm** (CAP-9) |
| Quan sát | SigNoz **chung máy**, trace 5% (từ 26/12) | cụm riêng hoặc SaaS, có lấy mẫu | chuyển ra ngoài (CAP-8) |
| Gateway | Spring Cloud Gateway (JVM) | Envoy/Kong/ALB + Gateway API | giữ, đo rồi mới xét Envoy. Không chọn ingress-nginx (ngừng bảo trì 3/2026 [nguồn 6]); cache của Envoy chưa dùng được cho production [nguồn 7] |
| Runtime | Java 21, luồng Tomcat thường | Java 21/25 + virtual threads | Java 25 LTS: virtual thread không còn bị ghim bởi `synchronized` (JEP 491, từ JDK 24 [nguồn 8]) |
| Bắn tải | k6 trên chính server | k6 trên máy/cụm riêng | chuyển ra ngoài (CAP-3) |

Cột "thường gặp" và "đề xuất" là nhận định của Claude trừ chỗ có [nguồn]. Không thêm HPA/nhiều replica: 1 máy đã hết CPU thì thêm pod không
thêm năng lực (chỉ có ích cho rollout). GC giữ Serial: container < 1.792 MB nên JVM tự chọn Serial [nguồn 9], hợp với heap nhỏ.

## 7. Sự cố trong lúc khảo sát
11:08:49 UTC: chạy `kubectl exec deploy/catalog-service -- java …` để xem cờ JVM → JVM thứ hai trong pod 512 MiB → pod **OOMKilled**, API catalog
lỗi ~43 giây, tự hồi phục 11:09:32. Bài học đã ghi vào `CLAUDE.md`.

## 8. Đo sau CAP-2 (2026-12-26, cùng ngày) [đo]
Kịch bản: chỉ `GET /api/catalog/events` (prod chưa có sự kiện nên không chạy được `browse`), k6 từ Mac qua tailnet, 15 giây/bậc, làm nóng JVM như nhau.

| | Trước (trace 100%) | Sau (trace 5%, gateway + catalog) |
|---|---|---|
| 300 rps | PASS, p95 198 ms | PASS, p95 236 ms |
| 400 rps | **FAIL**, đạt 300, p95 653 ms | **PASS**, đạt 396, p95 171 ms |
| 500 rps | – | FAIL, đạt 314, p95 902 ms |
| CPU phần quan sát ở bậc 400 (2 collector + ClickHouse) | 1,05 core | 0,43 core |
| CPU rảnh ở bậc 400 | 7% | 30% |

Mỗi cột là 1 lượt đo; riêng bậc 400 "sau" đo 2 lượt, đều PASS (p95 171 và 227 ms).

Phát hiện:
- **Phần chậm nằm ngoài gateway** (Wi-Fi hoặc `tailscaled`, chưa tách được – đo lại khi có dây LAN). Cùng lúc đó access log của gateway cho p95 9–48 ms ở 400 rps và 52–81 ms ở 500 rps, còn k6 thấy
  171–902 ms. Wi-Fi giật cả hai đầu: Mac→router trung bình 22 ms (có lúc 132), server→router 5 ms (có lúc 144).
- **`tailscaled` tốn 0,6–0,86 core** ở 400–500 rps để giải mã. Khách thật cũng đi qua nó (Funnel). Ở 400 rps, CPU mỗi request ≈ 4,5 ms,
  trong đó ~1,5 ms là `tailscaled`, nên trần qua TLS ≈ (3,4 − 1,0) ÷ 4,5 ms ≈ **530 rps** [ước tính].
- **Lỗi công cụ (đã sửa, #90):** k6 tính `delayAbortEval` từ đầu cả lượt test nên từ bậc hai trở đi bị chấm FAIL ngay giây đầu. Cả hai lần
  "500 rps FAIL" ngày 22/11 chỉ có ~1,2 giây tải. Nút bấm web có bản sửa sau khi Approve deploy.

## 9. Đo sau CAP-5 + CAP-7 (#92, 26–27/12) [đo]
k6 chạy trong server (nút `/admin/loadtest`), 30 giây/bậc, cùng ngưỡng trước và sau. Prod chỉ có 1 sự kiện công khai → gần như mọi request đọc trúng cache;
nhiều sự kiện hơn thì tỉ lệ trúng thấp hơn, chưa đo.

**Browse** (p95 < 300 ms)

| rps | Trước: đạt / p95 | Sau: đạt / p95 |
|---|---|---|
| 300 | 300 / 15 ms | 300 / 4 ms |
| 500 | 500 / 71 ms PASS | 500 / 4 ms PASS |
| 600 · 700 | 465 / 324 ms **FAIL** (600) | 700 / 8 ms PASS (700) |
| 1.100 | – | 1.098 / 49 ms PASS |
| 1.300 | – | 1.298 / 61 ms PASS |
| 1.500 | – | 1.455 / 163 ms PASS, bỏ 3% lượt; gateway 1,05 core, máy rảnh 27% |

**Purchase** (p95 < 1.500 ms, có QR p95 < 5 s; 0% lỗi trừ chỗ ghi rõ)

| Lượt/giây | Trước, đã nóng: đạt / p95 / có QR | Sau, đã nóng: đạt / p95 / có QR |
|---|---|---|
| 10 | 10 / 32 ms / 2,1 s | 10 / 43 ms / **0,7 s** |
| 15 | 15 / 35 ms / 2,1 s | 15 / 48 ms / **0,7 s** |
| 20 | 20 / 63 ms / 2,7 s PASS | 20 / 104 ms / **0,9 s** PASS |
| 25 | 18,8 / 807 ms / 9,4 s **FAIL** | 25 / 107 ms / **0,9 s** PASS |
| 30 | 16,9 / 1.310 ms / 12,7 s FAIL | 28,6 / 507 ms / 5,8 s **FAIL** (có QR) |

**Cần thận trọng với số 25/giây:** đó là lượt mua vé **thứ ba** sau deploy. Hai lượt trước đều FAIL:

| Lượt sau deploy | Bậc | Đạt | p95 | Có QR p95 |
|---|---|---|---|---|
| 1 (pod gateway mới ~3 phút) | 10 · 20 | 3,7 · 3,6 | 2,2 s · 3,8 s | 27 s · 30 s; bậc 20: lỗi 0,09%, 88% đơn có QR kịp giờ |
| 2 | 20 · 25 | 17,3 · 14,3 | 0,7 s · 1,5 s | 7,5 s · 15,8 s |
| 3 | 10 → 25 PASS | đủ | ≤ 107 ms | ≤ 0,95 s |

CPU 0% rảnh ở lượt 1 và 2. [suy đoán] JIT đang biên dịch; chưa profile lúc nguội để xác nhận. Trước #92, lượt thứ hai đã PASS 20/giây,
nên chưa loại trừ được bản mới khởi động chậm hơn. → CAP-11.

**Từ Mac qua HTTPS (tailnet), `browse` đủ 4 API, 15 giây/bậc, 2 lượt**

| rps | Lượt 1 | Lượt 2 | CPU máy (lượt 2) |
|---|---|---|---|
| 300 | PASS, p95 132 ms | PASS, p95 137 ms | rảnh 68%, `tailscaled` 0,36 core |
| 400 | – | FAIL (bỏ lượt), đạt 380, p95 253 ms | rảnh 54%, `tailscaled` 0,79 core |
| 500 | FAIL, đạt 345, p95 1.012 ms | PASS, đạt 492, p95 185 ms | rảnh 54%, `tailscaled` 0,67 core |

Kết quả dao động trong khi máy còn hơn nửa CPU → nghẽn ở đường truyền hoặc `tailscaled`, chưa tách được. Khách thật vào qua Funnel: **chưa đo**.

**Kiểm dữ liệu:** 8.861 thanh toán thành công = 8.861 đơn `CONFIRMED`; đơn nào cũng có vé; outbox không còn event chưa gửi.
**Lúc rollout #92:** 2/96 request dò bị mất kết nối (23:40:39 và 23:40:44, trước khi gateway được thay) – chưa rõ do máy bận hay do mạng.

## 10. Đo sau khi giao diện lên Vercel (`4caeaf5`, 2026-12-27) [đo]
**Mở trang** (HTML + JS + CSS, khoảng 16 giây, từ Mac; lượt "Vercel" gọi thêm `/api/catalog/events`, chạy ngay sau deploy)

| CPU (máy có 4 luồng) | Từ máy, 10 lượt/giây | Qua Vercel, 10,7 lượt/giây |
|---|---|---|
| Cả máy, phần tăng thêm | +0,56 | không thấy tăng (rảnh 1,15 → 0,95, dao động sau deploy) |
| `tailscaled` | 0,47 | 0,01 |
| gateway | 0,14 | 0,10 (lúc rảnh 0,03) |

**`browse` từ Mac qua HTTPS (tailnet), 15 giây/bậc**

| rps | ~2 phút sau deploy | Lượt sau, đã nóng |
|---|---|---|
| 300 | PASS, p95 420 ms | PASS, p95 280 ms |
| 400 | FAIL, đạt 392, p95 904 ms | PASS, đạt 397, p95 191 ms |
| 500 | FAIL, đạt 479, p95 1.510 ms | PASS, đạt 492, p95 576 ms |

Lượt đã nóng: CPU máy còn rảnh 44–73%. Đêm trước 400–500 rps cũng lúc đạt lúc không, nên **chưa kết luận được là nhanh hơn**.
**Purchase:** xem §11. Mua thử 1 vé ngay sau deploy: giữ vé 2,8 giây, có QR sau 3,6 giây (CAP-11).
**Lúc rollout:** 432/432 request dò thành công.

## 11. Đo lại purchase (`4caeaf5`, 2026-12-27 10:22–10:30) [đo]
k6 trong server, 30 giây/bậc, ngân hàng giả lập; không có thao tác nào lỗi, 100% đơn có QR. Ô ghi: đạt / p95 thao tác / có QR p95.

| Lượt/giây | Làm nóng (pod chạy được 12–18 phút, chưa có lượt mua nào) | Lượt A | Lượt B | CPU rảnh A · B |
|---|---|---|---|---|
| 10 | 10 / 300 ms / 2,0 s PASS | 10 / 111 ms / 0,9 s PASS | 10 / 23 ms / 0,6 s PASS | 5% · 45% |
| 15 | 12,2 / 1.100 ms / 9,3 s FAIL | 15 / 81 ms / 0,9 s PASS | 15 / 56 ms / 0,8 s PASS | 6% · 31% |
| 20 | 14,7 / 1.397 ms / 11,8 s FAIL | 20 / 115 ms / 1,1 s PASS | 20 / 80 ms / 0,8 s PASS | 4% · 12% |
| 25 | – | 24,8 / 325 ms / 4,0 s PASS | 24,5 / 371 ms / 4,2 s PASS | 0% · 7% |
| 30 | – | 24,4 / 1.074 ms / 11,1 s FAIL | 22,1 / 1.089 ms / 12,8 s FAIL | 0% · 0% |

- **25/giây lặp lại được nhưng sát ngưỡng** (có QR p95 ~4 s, ngưỡng 5 s). Đêm trước cùng bậc là 0,9 s; chưa rõ vì sao chậm hơn.
  Quá tải (bậc 30) thì lượng bán được không tăng mà còn giảm → cần CAP-6 / CAP-10.
- Pod đứng chờ 12–18 phút vẫn nguội: phải có lượt mua thật chạy qua thì mới nhanh lên → hợp với hướng tự làm nóng ở CAP-11.
- Nhiễu: bậc 30 của lượt B trùng lúc `apt-get` chạy trên máy (0,36 core).
- Dữ liệu: 6.830 thanh toán = 6.830 đơn `CONFIRMED` = 6.830 vé; outbox booking + payment trống.

## 12. Đo sau CAP-12a: 6 luồng chốt vé (2026-12-27 12:28–12:36) [đo]
Chỉ đổi `KAFKA_PAYMENT_CONCURRENCY` 3 → 6; chỉ booking khởi động lại, ngay trước khi đo. Cách đo như §11. Ô ghi: đạt / p95 thao tác / có QR p95.

| Lượt/giây | Làm nóng | Lượt A | Lượt B | CPU rảnh A · B |
|---|---|---|---|---|
| 10 | 10 / 41 ms / 0,7 s PASS | 10 / 23 ms / 0,6 s PASS | 10 / 19 ms / 0,6 s PASS | – |
| 15 | 15 / 41 ms / 0,7 s PASS | 15 / 25 ms / 0,6 s PASS | 15 / 17 ms / 0,6 s PASS | – |
| 20 | 20 / 63 ms / 0,7 s PASS | 20 / 44 ms / 0,7 s PASS | 20 / 27 ms / 0,6 s PASS | 27% · 29% |
| 25 | – | 25 / 37 ms / 0,6 s PASS | 25 / 45 ms / 0,7 s PASS | 19% · 23% |
| 30 | – | 30 / 135 ms / 1,0 s PASS | 30 / 122 ms / 1,5 s PASS | 3% · 7% |

- **30/giây đạt cả 2 lượt**, sáng nay trượt. Chưa thử cao hơn; CPU còn rảnh 3–7% nên trần có lẽ chỉ nhỉnh hơn 30 [ước tính].
- **Không quy hết cho 6 luồng được:** cùng bậc 20/giây, payment, notification, inventory, gateway cũng tốn ít CPU hơn lúc sáng dù không đổi gì
  (vd. notification 0,29 → 0,10 luồng). Các pod này đã chạy hơn 2 giờ và qua ~7.000 lượt mua nên JIT đã xong phần lớn. Muốn tách phải đo lại với 3 luồng khi máy cũng nóng như vậy.
- Hệ quả: **sáng nay đo lúc máy chưa nóng hẳn nên con số 25 là thấp**; giữ được độ nóng qua các lần deploy (CAP-11) đáng giá hơn đã nghĩ.

## 13. Đo ngay sau deploy CAP-12b + CAP-14 (2026-12-27 16:24–16:31, `eba90d1`) [đo]
booking, inventory, payment, catalog, gateway vừa khởi động lại (gateway mới chạy 1 phút); identity, notification, loadtest giữ nguyên từ sáng.
Cách đo như §11. Ô ghi: đạt / p95 thao tác / có QR p95.

| Lượt/giây | Làm nóng | Lượt A | Lượt B |
|---|---|---|---|
| 10 | 8,9 / 0,9 s / 9,1 s FAIL | – | – |
| 15 | 14,7 / 0,8 s / 3,8 s PASS | – | – |
| 20 | 17,2 / 1,6 s / 6,8 s FAIL | 20 / 0,4 s / 2,3 s PASS | 20 / 0,14 s / 1,1 s PASS |
| 25 | 18,6 / 2,7 s / 11,8 s FAIL | – | – |
| 30 | – | 27,2 / 1,3 s / 6,1 s FAIL | **30 / 0,44 s / 2,7 s PASS** |
| 35 | – | dừng sớm FAIL | 33,1 / 0,8 s / 6,0 s FAIL |
| 40 | – | – | 36,4 / 1,3 s / 6,0 s FAIL |

- **Chưa kết luận được CAP-12b + 14 nhanh hơn bao nhiêu.** Trưa nay (§12) đo lúc máy đã nóng hơn 2 giờ, lần này ngay sau deploy. CPU rảnh 0% ở mọi bậc,
  kể cả 20/giây (trưa nay 27–29%); lượt B hơn hẳn lượt A nên máy vẫn đang nóng dần. Cần đo lại khi máy nóng.
- **JIT là thứ ăn CPU:** từ lúc khởi động tới sau khi đo, luồng biên dịch C1/C2 chiếm inventory 50%, payment 41%, catalog 40%, booking 34%, gateway 30% CPU của tiến trình
  (`/proc/<pid>/task/*/stat`, gồm cả lúc khởi động) → củng cố CAP-11b/c.
- So với lần đo ngay sau deploy buổi sáng (§11), cùng thứ tự lượt: bậc 30 của lượt B từ 22,1 (FAIL) lên 30,0 (PASS). Khác nhau 4 thứ cùng lúc
  (6 luồng, theo lô, gộp SQL, chỉ 5 thay vì 8 service khởi động lại) nên không tách được phần của từng thứ.
- **Bán được cao nhất 36,4/giây** nhưng chưa đạt ngưỡng có QR < 5 s.
- **Rủi ro mới: RAM booking 90–91% giới hạn 512 MiB** ở bậc 35–40, sau khi hết tải vẫn 466 MiB. Chưa OOM, không pod nào restart. → CAP-17.
- Dữ liệu: 7.073 thanh toán = 7.073 đơn `CONFIRMED` = 7.073 vé = 7.073 lần chốt kho, đối chiếu theo từng mã đơn; outbox đã gửi hết; 0 lần đọc trễ.
- CAP-11a đúng ở lần deploy thật đầu tiên: chỉ 5 service đổi code khởi động lại; dò liên tục lúc rollout 512/512 request thành công.

## 14. Đo lại khi máy nóng, CAP-12b + CAP-14 (2026-12-27 16:37–16:42, `eba90d1`) [đo]
Không deploy gì từ §13; các service vừa đổi đã qua ~7.000 lượt mua. Cách đo như §11. Ô ghi: đạt / p95 thao tác / có QR p95.

| Lượt/giây | Lượt A | Lượt B | CPU rảnh A · B | Trưa nay, §12 (A · B) |
|---|---|---|---|---|
| 20 | 20 / 57 ms / 0,7 s PASS | 20 / 21 ms / 0,6 s PASS | 13% · 39% | 27% · 29% |
| 30 | 30 / 96 ms / 0,9 s PASS | 30 / 43 ms / 0,7 s PASS | 5% · 18% | 3% · 7%, có QR 1,0 · 1,5 s |
| 35 | 35 / 254 ms / 2,1 s PASS | 35 / 69 ms / 0,8 s PASS | 0% · 6% | chưa đo |
| 40 | 39,7 / 422 ms / 3,2 s PASS | 40 / 311 ms / 2,4 s PASS | 0% · 1% | chưa đo |

- **40/giây đạt cả 2 lượt**, là bậc cao nhất đã thử. CPU rảnh 0–1% nên coi 40 là trần thực tế [suy luận].
- Lượt B vẫn tốt hơn lượt A → máy còn nóng thêm trong lúc đo; booking từ 0,80 xuống 0,40 luồng ở cùng bậc 30.
- So với §12 ở bậc 30 (lượt B): CPU rảnh 7% → 18% dù booking, inventory, payment, gateway mới chạy ~20 phút (trưa nay các service trừ booking đã chạy hơn 2 giờ).
  Nên nhiều khả năng phần lợi này là của CAP-12b + 14 [suy luận]; hai thứ lên cùng một lần deploy nên không tách được.
- **RAM booking lên 93% giới hạn 512 MiB** → đã nâng 768 MiB sau khi đo (CAP-17, pro-ticket-workload #34).
- Ở bậc 40 Postgres (0,58–0,63 luồng) ngang booking; booking báo có luồng chờ kết nối DB (10/10).
- Dữ liệu: 7.496 thanh toán = 7.496 đơn `CONFIRMED` = 7.496 vé = 7.496 lần chốt kho, đối chiếu theo từng mã đơn; 0 đọc trễ; không pod nào restart.

## 15. Cùng code trên máy mạnh hơn (2026-12-27) [đo trên Mac + ước tính]
**Đo:** bản compose riêng trên Mac M1 Pro, mỗi service 1 bản, giới hạn nhân bằng `cpuset`, k6 ở 2 nhân riêng, 20 giây mỗi bậc, ngân hàng giả lập.
Không có SigNoz, trace, Tailscale. Tiêu chí như §11.

| Nhân cho hệ thống | Lượt mua/giây PASS | p95 thao tác / có QR p95 | CPU dùng | CPU mỗi lượt |
|---|---|---|---|---|
| 4 | 150 (bậc cao nhất đã thử) | 22 ms / 0,6 s | 3,1/4 | 21 ms |
| 8 | 250 | 39 ms / 0,7 s | 5,6/8 | 22 ms |

- CPU mỗi lượt gần như không đổi (21–29 ms) từ 60 tới 250/giây → **tăng CPU thì năng lực tăng theo, chưa gặp chỗ nghẽn trong code**.
- 8 nhân ở bậc 300 FAIL vì Docker chỉ có 4 GB RAM (swap, booking đứng một nhịp), CPU mới dùng 1,7 nhân → 250 chưa phải trần của 8 nhân.
- Mức 2 nhân bỏ: máy ngủ giữa bài đo.

**Ước tính cho AWS** = 24 ms × (Geekbench 6 đơn nhân M1 Pro ~2.400 ÷ Graviton4 ~1.910 [10]) × 1,2 cho trace + mạng ≈ 36 ms/lượt, chạy CPU tới 70%; sai số cỡ ±30%:
8 vCPU ≈ 150, 16 ≈ 300, 32 ≈ 600, 64 ≈ 1.200 lượt/giây. Cùng công thức cho máy `unbutu` (PassMark 1.486 so với 3.795 [1][11]) ra ~34/giây, đo thật 36–40.

**Trần không phụ thuộc số máy** (ước tính): Redis chạy lệnh trên 1 luồng, mỗi lượt ~0,32 ms → ~2.500 lượt/giây cho 1 sự kiện.
Chạy nhiều bản mỗi service: không sửa code Java, nhưng phải đặt `KAFKA_GROUP_INSTANCE_ID` khác nhau cho từng bản (chart đang dùng chung 1 giá trị), tăng số partition và pool DB.

**Bẫy khi dựng môi trường mới:** consumer khởi động trước khi topic đủ partition thì chỉ đọc 1/6 partition trong ~5 phút → vé không phát. Tạo topic trước khi bật service.
Khởi động lại trong 60 giây không sửa được (static membership giữ phân công cũ).

## Nguồn
1. https://www.cpubenchmark.net/cpu.php?id=2440
2. https://opentelemetry.io/docs/languages/java/sampling/
3. https://opentelemetry.io/docs/zero-code/java/agent/performance/
4. https://grafana.com/docs/k6/latest/testing-guides/running-large-tests/
5. https://tailscale.com/docs/features/tailscale-funnel
6. https://kubernetes.io/blog/2025/11/11/ingress-nginx-retirement/
7. https://www.envoyproxy.io/docs/envoy/latest/configuration/http/http_filters/cache_filter
8. https://openjdk.org/jeps/491
9. https://docs.oracle.com/en/java/javase/21/gctuning/ergonomics1.html
10. https://browser.geekbench.com/v6/cpu/7145387 (và các kết quả c7g/r8g cùng trang; số M1 Pro lấy từ kết quả MacBook Pro 2021)
11. https://www.cpubenchmark.net/compare/4765vs4104vs4584vs4580/Intel-i5-1235U-vs-Apple-M1-8-3200-MHz-vs-Apple-M1-Pro-8-3200-MHz-vs-Apple-M1-Pro-10-3200-MHz
