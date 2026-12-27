# Rà soát kiến trúc + luồng code mua vé (2026-12-27)

Câu hỏi: còn cải thiện được gì để bán vé nhanh hơn trên đúng máy này? Bản prod khi đo: `4caeaf5`. Task: `docs/tasks/capacity.md`.
Ký hiệu: **[đo]** = số lấy từ prod hôm nay; **[code]** = đọc từ mã nguồn; **[ước tính]** = suy luận của Claude, chưa kiểm chứng; **[n]** = nguồn cuối file.

## 1. Kết luận
1. **Độ trễ khi đông khách nằm ở một chặng**: booking đọc kết quả thanh toán từ Kafka rồi chốt vé. Từ 20 lên 30 lượt/giây, chặng này tăng 40 ms → 4,1 giây (p50);
   các chặng khác cộng lại tăng khoảng 0,24 → 1,8 giây.
2. **Sau deploy máy yếu là do JIT**: 57–65% CPU của các service Java backend kể từ lúc khởi động là để biên dịch code. Release nào cũng khởi động lại cả 8 service,
   kể cả khi chỉ sửa 1 file gateway, nên lần deploy nào cũng mất phần đã nóng.
3. **Trần 25 lượt/giây là do CPU**: máy tốn sẵn ~0,8/4 luồng khi không có khách, mỗi lượt mua tốn thêm ~0,12–0,135 giây CPU → (4 − 0,8) / 0,12–0,135 ≈ 24–27, khớp số đo.
   Muốn tăng trần phải giảm chi phí mỗi lượt mua hoặc giảm phần nền; thêm luồng hay thêm pod không tạo ra CPU.

## 2. Bằng chứng
### 2.1 Thời gian từng chặng [đo]
Lượt A 10:24–10:27, 2.837 đơn, ghép dấu thời gian trong 4 DB theo mã đơn. Ô ghi p50/p95, ms.

| Chặng | 10/s | 15/s | 20/s | 25/s | 30/s |
|---|---|---|---|---|---|
| Giữ vé → tạo thanh toán | 63/164 | 54/140 | 75/195 | 249/450 | 621/1.237 |
| Tạo thanh toán → mở trang ngân hàng | 26/87 | 19/65 | 30/87 | 127/270 | 379/945 |
| Mở trang → khách bấm trả | 22/68 | 19/61 | 25/66 | 107/256 | 371/957 |
| Trả → xử lý xong IPN | 17/53 | 17/63 | 24/92 | 98/226 | 194/884 |
| IPN → đẩy lên Kafka | 25/41 | 25/39 | 26/45 | 34/68 | 42/135 |
| **Kafka → kho chốt vé** | 35/84 | 29/93 | 40/231 | **935/2.783** | **4.123/7.377** |
| Kho chốt → đơn CONFIRMED | 8/22 | 8/24 | 10/31 | 21/55 | 22/94 |
| CONFIRMED → đẩy lên Kafka | 30/51 | 29/50 | 32/73 | 51/110 | 53/166 |
| Kafka → phát QR | 16/31 | 15/30 | 15/36 | 31/83 | 73/924 |
| **Tổng** | 251/541 | 228/571 | 299/838 | 1.736/3.573 | 6.745/9.787 |

Log booking cùng lúc: `KAFKA ĐỌC TRỄ payment.result.v1`, chờ tới 7.147 ms. Chặng này có **3 luồng** (`booking.kafka.payment-concurrency`), topic có 6 partition.
Mỗi message [code]: 2 SELECT → HTTP sang inventory (1 SELECT, 2 lệnh Redis, 1 transaction) → transaction 4 câu SQL → commit offset riêng (`ack-mode: record`).
Khi CPU hết, 3 luồng này phải tranh với các luồng HTTP đang nhận thêm khách, nên hàng đợi phình ra ở đây.

### 2.2 JIT [đo] – thời gian CPU của từng luồng từ lúc khởi động (~30 phút)
| Service | Tổng CPU | JIT | Khởi động | Việc thật (HTTP, Kafka, outbox) |
|---|---|---|---|---|
| booking | 241 s | 57% | 9% | 33% |
| payment | 187 s | 63% | 11% | 21% |
| inventory | 181 s | 57% | 12% | 28% |
| notification | 178 s | 65% | 12% | 22% |
| api-gateway | 266 s | 36% | 6% | 56% |

GC chỉ 1–2%. Bậc 10/giây: lượt A máy rảnh 5%, lượt B chạy sau đó 3 phút rảnh 45% → JIT vẫn đang chạy trong lượt A. Vì vậy trần khi đã nóng hẳn **có thể cao hơn 25, chưa đo**.
Release [code]: `release.yml` build và đổi digest của mọi service. `31a4870 → 4caeaf5` chỉ đổi code gateway, nhưng cả 8 service đều khởi động lại.

### 2.3 Việc phải làm cho mỗi lượt mua [code + đo]
| | Số lượng | Ghi chú |
|---|---|---|
| Câu SQL | ~44 | trong đó ngân hàng giả lập ~9 |
| Transaction có ghi | ~15 | ngân hàng giả lập 5; relay outbox gom nhiều đơn khi đông |
| HTTP nội bộ | 4 | booking→inventory ×2, booking→payment, ngân hàng giả lập→payment |
| HTTP qua gateway | 5,0 ở ≤ 20/s → 6–6,8 ở 25/s → **10,9 ở 30/s** | hỏi lặp chờ QR: càng chậm càng hỏi nhiều → tải tự tăng |
| Lần ghi vào index bảng `bookings` | tới ~44 | (1 INSERT + 3 UPDATE) × 11 index, vài index chỉ gồm một phần số dòng; **0/47.244** UPDATE là HOT |

Khách gặp **hết vé** vẫn tốn 2 transaction ghi (INSERT rồi UPDATE thành CANCELLED). Giờ mở bán, đây là số đông.

### 2.4 Chi phí nền khi không có khách [đo, 12 giây]
~0,8/4 luồng: ClickHouse 0,18 · k3s 0,14 · containerd + shim 0,15 · collector, SigNoz, keeper 0,09 · các pod Java ~0,1.
Postgres, Redis, Redpanda dùng probe kiểu `exec` mỗi 5–20 giây (riêng Redpanda chạy `rpk` ~9 lần/phút). Tài liệu Kubernetes lưu ý `exec` tạo tiến trình mới mỗi lần, chu kỳ ngắn thì tốn CPU, nên cân nhắc kiểu khác [1]. Chưa tách được phần probe trong 0,15 luồng của containerd.

### 2.5 Đã loại trừ [đo]
Giảm xung do nhiệt (0 lần), chờ ổ đĩa (0,1%), GC (1–2%), Redis (~0,02 luồng). Postgres dùng 0,36–0,45 luồng: có phần để giảm nhưng không phải nút thắt.

## 3. Giải pháp cho luồng code
### 3.1 Chốt vé theo lô (CAP-12) – làm trước
- **Bước a, chỉ đổi cấu hình:** 3 → 6 luồng (tối đa có ích vì topic có 6 partition). Kỳ vọng giảm chờ QR ở 25/giây, không tăng trần.
- **Bước b, đổi code:** listener nhận cả lô thay vì từng message.
```
Nay   : mỗi đơn = 2 SELECT + 1 HTTP + 1 tx kho + 1 tx đơn + 1 commit offset
Đề xuất: mỗi lô  = 1 SELECT (N đơn) + 1 HTTP commit-batch + 1 tx kho + 1 tx đơn + 1 commit offset
```
  Spring Kafka: listener theo lô không dùng được `AckMode.RECORD`, phải là `BATCH` (commit sau khi xử lý hết lô) [2].
  Kho: cộng dồn theo hạng vé rồi `UPDATE stock` một lần → bớt giữ khoá trên dòng nóng.
  An toàn: mỗi bước đã idempotent theo mã đơn nên đọc lại lô không bán trùng. Lô vượt số vé → rơi về xử lý từng đơn. Một đơn lỗi không được chặn cả lô.

### 3.2 Giữ vé trước, ghi đơn một lần (CAP-13)
```
Nay   : tx INSERT PENDING → giữ vé (Redis) → tx UPDATE hạn giữ → 2 SELECT         hết vé: 2 lần ghi DB
Đề xuất: SELECT theo Idempotency-Key → giữ vé (Redis) → tx INSERT đơn + dòng vé    hết vé: 0 lần ghi DB
```
Đúng với thiết kế ban đầu ở `ARCHITECTURE.md` §4.2.1; code hiện làm ngược lại. Các điểm phải giữ:
- Mã đơn sinh cố định từ (tài khoản, Idempotency-Key) → 2 request trùng giữ đúng một chỗ (`reserve.lua` trả kết quả cũ nếu hold còn).
- **Phải** SELECT theo key trước khi giữ: đơn đã chốt thì hold bị xoá, gọi `reserve` lại sẽ lấy thêm vé.
- Ghi đơn lỗi → nhả vé; nhả lỗi → hold tự hết hạn sau 10 phút (sweeper đã có).
- Giới hạn 4 vé: kiểm sơ bộ trước, kiểm lại trong transaction có khoá; vượt → nhả vé.
- Đổi hành vi cần người dùng đồng ý: gọi lại cùng key sau khi hết vé sẽ **thử lại**, không trả lại lỗi cũ.

### 3.3 Gộp câu SQL (CAP-14)
| Chỗ | Nay | Đề xuất |
|---|---|---|
| Tạo thanh toán | 4 SELECT cùng `booking_id` | 1 SELECT mọi lần thử, chọn trong Java |
| Checkout | SELECT + UPDATE | `UPDATE … RETURNING`, chỉ SELECT khi không khớp |
| CONFIRMED | UPDATE + 2 SELECT + INSERT outbox | `UPDATE … RETURNING` + dùng lại dòng vé đã đọc |
| Giá + tên sự kiện | đọc DB mỗi đơn | cache trong RAM, TTL ngắn (booking đã đồng bộ trễ với catalog sẵn) |

### 3.4 Không để quá tải tự nặng thêm (CAP-6)
- Giới hạn số lượt giữ vé xử lý cùng lúc ở gateway; vượt → 429 + `Retry-After`. Ưu tiên đơn đã giữ vé hơn khách mới. Google SRE khuyên bỏ bớt tải ở phía trước khi vượt năng lực và để client lùi dần có ngẫu nhiên [3].
- Giao diện: chờ QR lùi dần 1 → 2 → 4 giây có ngẫu nhiên (nay cố định 1–2 giây). k6 đang hỏi mỗi 0,5 giây, dày hơn khách thật → sửa cho giống rồi **đo lại mốc cũ**.

### 3.5 Giữ máy nóng qua các lần deploy (CAP-11)
- **a.** Release chỉ build service có thay đổi (so với `appVersion` đang chạy trong GitOps, không so với commit liền trước; `libs/` đổi thì tính cả service phụ thuộc).
  Job deploy đã chạy được với danh sách một phần; chỉ bước "chờ gateway báo đúng SHA" cần sửa.
- **b.** Service tự gọi các đoạn code hay dùng trước khi báo sẵn sàng (không ghi dữ liệu thật).
- **c.** Java 25 + AOT cache: từ Java 25 cache giữ cả hồ sơ method [4]; Spring Boot hỗ trợ từ Java 25 [5]. Chỉ có lợi nếu lượt tập chạy đúng luồng mua vé. Chưa có số đo cho dự án này.

### 3.6 Giảm phần nền
- CAP-15: đổi probe Redpanda sang `httpGet` (admin API), Postgres/Redis sang `tcpSocket` hoặc giãn chu kỳ.
- CAP-8: chuyển SigNoz khỏi máy, bớt ~0,23 luồng lúc rảnh và ~0,45 luồng khi đông [đo].
- CAP-16: bớt index của `bookings`/`payments`. UPDATE chỉ được HOT khi không đụng cột có index [6]; `status` đang nằm trong index phục vụ trang admin.
- Ngân hàng giả lập: 5 transaction/lượt chỉ để giả VNPay. Có thể đặt `SET LOCAL synchronous_commit TO OFF` cho **riêng** các bảng `mockbank_*`: mất vài giao dịch cuối nếu sập, không hỏng dữ liệu [7].
  **Không** làm vậy với đơn, thanh toán, vé.

## 4. Thứ tự và kỳ vọng
| # | Việc | Loại | Kỳ vọng [ước tính] | Đo bằng |
|---|---|---|---|---|
| 1 | CAP-12a: 6 luồng chốt vé | cấu hình | chờ QR ở 25/giây giảm, trần không đổi | QR p95 ở 25/giây (nay ~4 s) |
| 2 | CAP-11a: chỉ deploy service có đổi | CI/CD | service không đổi giữ nguyên độ nóng | đổi 1 service → pod khác không restart |
| 3 | CAP-12b + 13 + 14 | code | CPU mỗi lượt mua giảm ~20% | CPU/lượt mua (nay 0,12–0,135 s) |
| 4 | CAP-6 | code | quá tải vẫn giữ ≥ 90% trần | bắn 50/giây |
| 5 | CAP-8 + 15 | hạ tầng | nền 0,8 → ~0,5 luồng | `top` lúc rảnh |

Đủ cả 5: (4 − 0,5) / 0,10 ≈ **35 lượt/giây** [ước tính]. Muốn hơn nhiều nữa thì cần thêm CPU.

## 5. Đã cân nhắc, chưa làm
- **Virtual threads:** đổi so với đề xuất trước. Oracle ghi rõ chúng không chạy code nhanh hơn, chỉ giúp chứa nhiều việc chờ hơn [8]; máy này thiếu CPU chứ không thiếu luồng.
- **Thêm pod:** 1 máy đã hết CPU, thêm JVM là thêm JIT và RAM.
- **Gộp booking + inventory + payment thành 1 service:** bớt được HTTP nội bộ và số JVM, có lẽ là cách giảm CPU mạnh nhất trên 1 máy nhỏ [ước tính]. Đổi lại bỏ mô hình microservice là mục tiêu của dự án.
- **GraalVM native:** bỏ được JIT nhưng OTel Java agent không dùng được theo cách hiện tại; phải làm lại phần quan sát (hiểu biết chung, chưa tra nguồn).

## 6. Giới hạn của lần rà soát
Bảng chặng lấy từ 1 lượt (A), lúc JIT còn chạy. Thời gian JIT cộng dồn từ lúc khởi động, gồm cả rollout và lượt `browse`. Số câu SQL đếm từ code. Chưa thử giải pháp nào.

## Nguồn
1. https://kubernetes.io/docs/concepts/workloads/pods/probes/
2. https://docs.spring.io/spring-kafka/reference/4.0/kafka/receiving-messages/message-listeners.html · https://docs.spring.io/spring-kafka/api/org/springframework/kafka/listener/ContainerProperties.AckMode.html
3. https://sre.google/sre-book/service-best-practices/
4. https://docs.spring.io/spring-framework/reference/7.0/integration/aot-cache.html
5. https://docs.spring.io/spring-boot/4.0.0/reference/packaging/aot-cache.html
6. https://www.postgresql.org/docs/current/storage-hot.html
7. https://www.postgresql.org/docs/current/wal-async-commit.html
8. https://docs.oracle.com/en/java/javase/25/core/virtual-threads.html
