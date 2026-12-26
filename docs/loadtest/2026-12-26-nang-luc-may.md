# Năng lực tối đa của máy `unbutu` – số đo, cách tính, mục tiêu (2026-12-26)

Câu hỏi: với đúng chiếc laptop này, hệ thống phục vụ được tối đa bao nhiêu? Các bước để tăng: `docs/tasks/capacity.md`.
Ký hiệu: **[đo]** = đo trên máy / lấy từ `loadtest_db.runs`; **[nguồn]** = tài liệu chính thức (cuối file); **[ước tính]** = suy luận của
Claude từ số đo, **chưa kiểm chứng** – chỉ thay bằng số thật sau khi đo lại.

## 1. Kết luận
| Mốc | Xem sự kiện (`browse`) | Mua vé đủ luồng (`purchase`) | Loại số |
|---|---|---|---|
| **Trước đợt 1** | **400 rps** (bậc 500 chưa kết luận được, xem §8) | **10 lượt/giây** (≈ 70 request/giây) | [đo] 2026-11-22 |
| Sau đợt 1 (cấu hình) | ~500 rps qua TLS từ ngoài · 600–800 rps nếu đo tại gateway | 15–20 lượt/giây | [ước tính], một phần đã đo ở §8 |
| Sau đợt 2 (code + chuyển SigNoz ra ngoài) | 1.000–1.800 rps | 25–35 lượt/giây (≈ 90–125 nghìn đơn/giờ) | [ước tính] |
| Sau đợt 3 (CDN) | biên trả lời, máy gần như không nhận thêm tải đọc | như đợt 2 (ghi không cache được) | [ước tính] |

**Giới hạn là CPU**, không phải RAM, ổ đĩa, Postgres hay Redis.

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
| Quan sát | SigNoz **chung máy**, trace 100% | cụm riêng hoặc SaaS, có lấy mẫu | lấy mẫu ngay; chuyển ra ngoài (CAP-8) |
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
