# Bài làm CinemaBox – Database + Backend

Họ tên: Nguyễn Mạnh Hùng
Mã sinh viên: B24DTCN422
Lớp: K24CNTT1

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [ ] Endpoint GET /api/movies/{id}/showtimes
- [x] F1  - [x] F2  - [x] F3  - [x] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Em sử dụng **khoá bi quan ở mức dòng CSDL (`@Lock(LockModeType.PESSIMISTIC_WRITE)` tương ứng `SELECT ... FOR UPDATE`)** trên bản ghi `showtimes` thông qua `ShowtimeRepository.findByIdForUpdate`, kết hợp lớp bảo vệ thứ hai ngay trong CSDL là ràng buộc `CONSTRAINT chk_showtimes_available_seats CHECK (available_seats >= 0)` trong `schema.sql`. Lý do chọn khoá bi quan trong cùng transaction thay vì tách trừ ghế trước rồi gọi thanh toán ngoài transaction (reserve-then-compensate) là để đảm bảo khi có request bị thanh toán từ chối xen lẫn, các request hợp lệ chạy đồng thời sẽ chờ transaction trước commit hoặc rollback rồi mới đọc số ghế thật — nhờ đó vừa không bao giờ bán vượt ghế, vừa không bị từ chối oan bằng `409 NOT_ENOUGH_SEATS` (đồng thời phù hợp với cấu hình `LOCK_TIMEOUT=10000` của H2). Đối với API huỷ vé `POST /api/bookings/{id}/cancel`, em khoá dòng `Booking` trước rồi mới khoá dòng `Showtime` để chống hoàn ghế trùng khi nhiều request huỷ cùng một vé mà không gây deadlock với luồng đặt vé. Cơ chế này đã được kiểm chứng bằng các bài test đa luồng sử dụng `ExecutorService` + `CountDownLatch` trong `BookingApiTest` (chạy đồng thời 20 luồng đặt vé, chạy đồng thời hỗn hợp request hợp lệ và request lỗi thanh toán, và 6 luồng huỷ cùng một vé).

### Cách bạn hoàn tác khi thanh toán lỗi

Toàn bộ luồng xử lý của `BookingService.createBooking` được bọc trong một transaction duy nhất (`@Transactional(rollbackFor = Exception.class)`). Sau khi khoá dòng `Showtime`, kiểm tra còn đủ ghế và tính `totalAmount`, hệ thống trừ `available_seats` và gọi `saveAndFlush` trong transaction trước khi gọi `PaymentGateway.charge(customerId, totalAmount)`. Khi cổng thanh toán từ chối và ném `PaymentFailedException` (một `RuntimeException`), Spring tự động **rollback toàn bộ transaction**: `available_seats` của suất chiếu trở về đúng giá trị ban đầu, không có bản ghi `Booking` nào (đặc biệt không có vé `CONFIRMED` nào) được lưu xuống CSDL, khoá dòng được giải phóng và `GlobalExceptionHandler` trả về `402 PAYMENT_FAILED` theo đúng định dạng `ApiError`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

Lớp test: `vn.rikkei.cinemabox.BookingApiTest` (`src/test/java/vn/rikkei/cinemabox/BookingApiTest.java`)

1. `datVeThanhCongKhachStandard`: Kiểm tra đặt vé hợp lệ cho khách `STANDARD` trả về `201`, đủ các trường JSON (`id`, `customerId`, `showtimeId`, `quantity`, `totalAmount`, `status = CONFIRMED`, `paymentRef` dạng `PAY-...`, `createdAt`) và trừ đúng `available_seats`.
2. `datVeKhachGoldGiam5PhanTramVaLamTronXuong`: Kiểm tra khách hạng `GOLD` được giảm 5% và làm tròn xuống tới đồng với giá lẻ `75.001` (`75001 × 95% = 71250.95 -> 71250`).
3. `datVeSaiValidationTraVe400`: Kiểm tra thiếu trường bắt buộc và `quantity` ngoài khoảng `[1..5]` (`0`, `6`) đều trả về `400 VALIDATION_FAILED`.
4. `datVeKhongTimThayKhachHoacSuatChieuTraVe404`: Kiểm tra `customerId` hoặc `showtimeId` không tồn tại trả về `404 NOT_FOUND`.
5. `datVeKhongDuGheTraVe409VaGiuNguyenDuLieu`: Kiểm tra đặt vượt số ghế còn trống trả về `409 NOT_ENOUGH_SEATS`, giữ nguyên `available_seats` và không tạo booking nào.
6. `thanhToanBiTuChoiHoanTacDuLieu`: Kiểm tra thanh toán vượt hạn mức `1.000.000` đồng trả về `402 PAYMENT_FAILED`, hoàn tác hoàn toàn `available_seats` và không lưu vé `CONFIRMED`; đồng thời kiểm tra biên đúng `1.000.000` đồng đặt thành công `201`.
7. `huyVeConfirmedTraLaiGheVaChanHuyLanHai`: Kiểm tra `POST /api/bookings/{id}/cancel` huỷ vé `CONFIRMED` thành công (`200`, `status = CANCELLED`, hoàn trả ghế), huỷ lại lần 2 trả `409 INVALID_STATE` và huỷ vé không tồn tại trả `404 NOT_FOUND`.
8. `rangBuocCoSoDuLieuKhongChoPhepAvailableSeatsAm`: Kiểm tra trực tiếp ràng buộc `CHECK (available_seats >= 0)` trong H2 chặn mọi câu lệnh SQL cập nhật `available_seats < 0` (`DataIntegrityViolationException`).
9. `datVeDongThoiNhieuLuongKhongBanVuotSoGhe`: Kiểm tra 20 luồng đồng thời đặt 1 vé vào suất chiếu còn 10 ghế -> đúng 10 request `201`, 10 request `409`, `available_seats = 0`, mọi vé `CONFIRMED` đều có `paymentRef` và thoả bất biến `ghế ban đầu = ghế còn lại + tổng vé CONFIRMED`.
10. `datVeDongThoiLanRequestThanhToanThatBaiKhongTuChoiOanRequestHopLe`: Kiểm tra 5 request hợp lệ (×2 ghế = 10 ghế) chạy đồng thời với 7 request vượt hạn mức thanh toán (×5 ghế) trên suất chiếu còn đúng 10 ghế -> cả 5 request hợp lệ đều thành công `201` (không bị từ chối oan `409`), request vượt hạn mức trả `402` hoặc `409`, dữ liệu nhất quán.
11. `datVeDongThoiDuGheLanThanhToanThatBaiTraDungMa402Va201`: Kiểm tra 6 request hợp lệ (×2 ghế) + 6 request vượt hạn mức (×5 ghế) chạy đồng thời trên suất chiếu 30 ghế -> đúng 6 mã `201` và 6 mã `402 PAYMENT_FAILED`, còn lại đúng 18 ghế và chỉ có 6 vé `CONFIRMED`.
12. `huyVeDongThoiChiHoanTraGheDungMotLan`: Kiểm tra 6 luồng cùng gọi huỷ một vé đồng thời -> chỉ đúng 1 luồng trả `200`, 5 luồng trả `409 INVALID_STATE` và ghế chỉ được cộng lại đúng 1 lần.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | So sánh các phương án chống bán vượt số ghế khi nhiều request gọi `POST /api/bookings` đồng thời, biết `FakePaymentGateway.charge` tốn ~80 ms và có thể ném `PaymentFailedException`. | Đề xuất 2 cách: (1) Trừ ghế và commit ở TX1 -> gọi `charge` ngoài TX -> nếu lỗi thì mở TX2 cộng lại ghế (compensating); (2) Dùng `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`SELECT ... FOR UPDATE`) trên `Showtime` trong cùng `@Transactional`. | **Bỏ cách (1), giữ cách (2).** Cách (1) khiến request hợp lệ đến trong lúc request lỗi thanh toán đang giữ tạm ghế bị từ chối oan `409 NOT_ENOUGH_SEATS` dù thực tế vẫn còn ghế. Cách (2) tránh từ chối oan và tự động rollback khi `PaymentFailedException` xảy ra. **Kiểm chứng:** chạy test `datVeDongThoiLanRequestThanhToanThatBaiKhongTuChoiOanRequestHopLe` (5 request hợp lệ × 2 ghế + 7 request lỗi thanh toán × 5 ghế trên suất 10 ghế) — cả 5 request hợp lệ đều nhận `201`, không có `409` oan. |
| 2 | Cách tính `totalAmount` khi khách hạng `GOLD` được giảm 5% và làm tròn xuống tới đồng mà không bị sai số. | Gợi ý tính `(long) Math.floor(price * quantity * 0.95)`. | **Sửa** thành phép toán số nguyên `(Math.multiplyExact(unitPrice, quantity) * 95L) / 100L`. Lý do: `double` không biểu diễn chính xác `0.95` ở hệ nhị phân nên có thể gây lệch 1 đồng ở giá trị biên, còn chia nguyên trên `long` dương cho kết quả làm tròn xuống chính xác tuyệt đối. **Kiểm chứng:** test `datVeKhachGoldGiam5PhanTramVaLamTronXuong` với giá `75.001` đồng trả đúng `71.250`. |
| 3 | Thiết kế DTO `BookingRequest`/`BookingResponse` và bổ sung `@ExceptionHandler` trong `GlobalExceptionHandler` cho các mã `400 VALIDATION_FAILED`, `402 PAYMENT_FAILED`, `409 NOT_ENOUGH_SEATS`, `409 INVALID_STATE`. | Gợi ý gắn `@NotNull @Positive` cho `customerId`, `showtimeId`, `@Min(1) @Max(5)` cho `quantity`; map các exception về `ApiError`. | **Giữ** cấu trúc DTO và mapping `ApiError`, nhưng **bỏ `@Positive`** trên `customerId` và `showtimeId` (chỉ giữ `@NotNull`) vì theo đề, khách hoặc suất chiếu không tồn tại cần trả `404 NOT_FOUND` chứ không phải `400`; đồng thời thêm `@JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")` cho `createdAt` để khớp định dạng mẫu. **Kiểm chứng:** `datVeSaiValidationTraVe400`, `datVeKhongTimThayKhachHoacSuatChieuTraVe404` và `datVeThanhCongKhachStandard` đều pass. |
| 4 | Cài đặt `POST /api/bookings/{id}/cancel` và bổ sung ràng buộc trong `schema.sql` để `available_seats` không bao giờ âm. | Gợi ý tìm booking bằng `findById`, đổi trạng thái sang `CANCELLED`, cộng lại ghế cho `Showtime`; thêm `CHECK (available_seats >= 0)` và `CHECK (quantity BETWEEN 1 AND 5)` vào `schema.sql`. | **Sửa** phần huỷ vé sang dùng `findByIdForUpdate` (`PESSIMISTIC_WRITE`) trên cả `Booking` và `Showtime` để chống hoàn ghế 2 lần khi huỷ trùng đồng thời; **bỏ** ràng buộc `CHECK (quantity BETWEEN 1 AND 5)` vì kiểm tra `data.sql` thấy có dữ liệu mẫu `quantity = 6` (thêm vào sẽ làm lỗi khởi động CSDL), chỉ giữ `CHECK (available_seats >= 0)`. **Kiểm chứng:** test `huyVeDongThoiChiHoanTraGheDungMotLan`, `rangBuocCoSoDuLieuKhongChoPhepAvailableSeatsAm` và toàn bộ `./gradlew test` đều chạy xanh. |
