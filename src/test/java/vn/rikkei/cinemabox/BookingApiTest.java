package vn.rikkei.cinemabox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.rikkei.cinemabox.booking.Booking;
import vn.rikkei.cinemabox.booking.BookingRepository;
import vn.rikkei.cinemabox.movie.Movie;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.showtime.Room;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * Bộ kiểm thử tự động cho Pha 2: đặt vé, giảm giá GOLD, hoàn tác khi thanh toán lỗi,
 * huỷ vé, ràng buộc CSDL và kiểm thử đồng thời nhiều luồng.
 */
@SpringBootTest
@AutoConfigureMockMvc
class BookingApiTest {

    private static final Long GOLD_CUSTOMER_ID = 1L;
    private static final Long STANDARD_CUSTOMER_ID = 2L;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Showtime createTestShowtime(long price, int availableSeats) {
        Movie movie = movieRepository.findById(1L).orElseThrow();
        Room room = roomRepository.findById(1L).orElseThrow();

        Showtime showtime = new Showtime();
        showtime.setMovie(movie);
        showtime.setRoom(room);
        showtime.setStartTime(LocalDateTime.of(2026, 12, 20, 19, 0));
        showtime.setPrice(price);
        showtime.setAvailableSeats(availableSeats);
        return showtimeRepository.saveAndFlush(showtime);
    }

    @Test
    void datVeThanhCongKhachStandard() throws Exception {
        Showtime showtime = createTestShowtime(80_000L, 10);

        String body = """
                { "customerId": %d, "showtimeId": %d, "quantity": 2 }
                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId());

        MvcResult result = mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.customerId").value(STANDARD_CUSTOMER_ID))
                .andExpect(jsonPath("$.showtimeId").value(showtime.getId()))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(160_000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty())
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(json.get("paymentRef").asText()).startsWith("PAY-");

        Showtime updated = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertThat(updated.getAvailableSeats()).isEqualTo(8);
    }

    @Test
    void datVeKhachGoldGiam5PhanTramVaLamTronXuong() throws Exception {
        // 75001 * 1 * 95% = 71250.95 -> làm tròn xuống tới đồng là 71250
        Showtime showtime = createTestShowtime(75_001L, 10);

        String body = """
                { "customerId": %d, "showtimeId": %d, "quantity": 1 }
                """.formatted(GOLD_CUSTOMER_ID, showtime.getId());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(71_250))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        Showtime updated = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertThat(updated.getAvailableSeats()).isEqualTo(9);
    }

    @Test
    void datVeSaiValidationTraVe400() throws Exception {
        // Thiếu trường bắt buộc
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "quantity": 2 }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details").isNotEmpty());

        // quantity = 0 (< 1)
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 9, "quantity": 0 }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        // quantity = 6 (> 5)
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 9, "quantity": 6 }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    void datVeKhongTimThayKhachHoacSuatChieuTraVe404() throws Exception {
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 99999, "showtimeId": 9, "quantity": 1 }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 99999, "quantity": 1 }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void datVeKhongDuGheTraVe409VaGiuNguyenDuLieu() throws Exception {
        Showtime showtime = createTestShowtime(80_000L, 2);

        String body = """
                { "customerId": %d, "showtimeId": %d, "quantity": 3 }
                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));

        Showtime after = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertThat(after.getAvailableSeats()).isEqualTo(2);
        assertThat(bookingRepository.findByShowtimeId(showtime.getId())).isEmpty();
    }

    @Test
    void thanhToanBiTuChoiHoanTacDuLieu() throws Exception {
        // Giá 250.000 x 5 vé = 1.250.000 > hạn mức 1.000.000 -> FakePaymentGateway ném PaymentFailedException
        Showtime showtime = createTestShowtime(250_000L, 10);

        String failBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 5 }
                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(failBody))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

        // Kiểm chứng dữ liệu được hoàn tác hoàn toàn: ghế vẫn là 10, không có vé CONFIRMED nào
        Showtime afterFailure = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertThat(afterFailure.getAvailableSeats()).isEqualTo(10);
        assertThat(bookingRepository.findByShowtimeId(showtime.getId())).isEmpty();

        // Biên hợp lệ: 250.000 x 4 vé = 1.000.000 (bằng đúng hạn mức) -> đặt thành công
        String okBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 4 }
                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId());

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(okBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(1_000_000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        Showtime afterSuccess = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertThat(afterSuccess.getAvailableSeats()).isEqualTo(6);
    }

    @Test
    void huyVeConfirmedTraLaiGheVaChanHuyLanHai() throws Exception {
        Showtime showtime = createTestShowtime(90_000L, 10);

        String createBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 3 }
                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId());

        MvcResult createResult = mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn();

        long bookingId = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asLong();
        assertThat(showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats()).isEqualTo(7);

        // Huỷ lần 1: thành công 200, status = CANCELLED, trả lại 3 ghế
        mvc.perform(post("/api/bookings/{id}/cancel", bookingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId))
                .andExpect(jsonPath("$.customerId").value(STANDARD_CUSTOMER_ID))
                .andExpect(jsonPath("$.showtimeId").value(showtime.getId()))
                .andExpect(jsonPath("$.quantity").value(3))
                .andExpect(jsonPath("$.totalAmount").value(270_000))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty())
                .andExpect(jsonPath("$.createdAt").isNotEmpty());

        assertThat(showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats()).isEqualTo(10);

        // Huỷ lần 2: vé không còn ở trạng thái CONFIRMED -> 409 INVALID_STATE
        mvc.perform(post("/api/bookings/{id}/cancel", bookingId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        assertThat(showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats()).isEqualTo(10);

        // Huỷ vé không tồn tại -> 404 NOT_FOUND
        mvc.perform(post("/api/bookings/999999/cancel"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void rangBuocCoSoDuLieuKhongChoPhepAvailableSeatsAm() {
        Showtime showtime = createTestShowtime(80_000L, 5);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE showtimes SET available_seats = -1 WHERE id = ?", showtime.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);

        Showtime unchanged = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertThat(unchanged.getAvailableSeats()).isEqualTo(5);
    }

    @Test
    void datVeDongThoiNhieuLuongKhongBanVuotSoGhe() throws Exception {
        int initialSeats = 10;
        int totalRequests = 20;
        Showtime showtime = createTestShowtime(80_000L, initialSeats);

        String body = """
                { "customerId": %d, "showtimeId": %d, "quantity": 1 }
                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId());

        List<Integer> statuses = executeConcurrently(totalRequests, () -> mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn()
                .getResponse()
                .getStatus());

        long createdCount = statuses.stream().filter(s -> s == 201).count();
        long conflictCount = statuses.stream().filter(s -> s == 409).count();

        assertThat(createdCount).isEqualTo(initialSeats);
        assertThat(conflictCount).isEqualTo(totalRequests - initialSeats);

        Showtime after = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertThat(after.getAvailableSeats()).isEqualTo(0);

        List<Booking> bookings = bookingRepository.findByShowtimeId(showtime.getId());
        List<Booking> confirmedBookings = bookings.stream()
                .filter(b -> "CONFIRMED".equals(b.getStatus()))
                .toList();

        int soldSeats = confirmedBookings.stream().mapToInt(Booking::getQuantity).sum();
        assertThat(confirmedBookings).hasSize(initialSeats);
        assertThat(after.getAvailableSeats() + soldSeats).isEqualTo(initialSeats);
        assertThat(confirmedBookings).allSatisfy(b -> assertThat(b.getPaymentRef()).isNotBlank());
    }

    @Test
    void datVeDongThoiLanRequestThanhToanThatBaiKhongTuChoiOanRequestHopLe() throws Exception {
        // Suất chiếu còn đúng 10 ghế, giá 250.000:
        // - 5 request hợp lệ (mỗi request 2 vé = 500.000) cần tổng cộng 10 ghế -> PHẢI thành công cả 5
        // - 7 request bị từ chối thanh toán (mỗi request 5 vé = 1.250.000) chạy đồng thời
        int initialSeats = 10;
        Showtime showtime = createTestShowtime(250_000L, initialSeats);

        String validBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 2 }
                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId());
        String failPaymentBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 5 }
                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId());

        List<Callable<RequestResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            tasks.add(() -> performBooking("VALID", validBody));
        }
        for (int i = 0; i < 7; i++) {
            tasks.add(() -> performBooking("FAIL_PAYMENT", failPaymentBody));
        }

        List<RequestResult> results = executeMixedConcurrently(tasks);

        List<RequestResult> validResults = results.stream().filter(r -> "VALID".equals(r.type())).toList();
        List<RequestResult> failResults = results.stream().filter(r -> "FAIL_PAYMENT".equals(r.type())).toList();

        // Không có request hợp lệ nào bị từ chối oan bằng 409 NOT_ENOUGH_SEATS
        assertThat(validResults).allSatisfy(r -> assertThat(r.status()).isEqualTo(201));

        // Request vượt hạn mức chỉ có thể nhận 402 (khi còn >= 5 ghế) hoặc 409 (khi đã bán gần hết < 5 ghế)
        assertThat(failResults).allSatisfy(r -> assertThat(r.status()).isIn(402, 409));

        Showtime after = showtimeRepository.findById(showtime.getId()).orElseThrow();
        List<Booking> confirmed = bookingRepository.findByShowtimeId(showtime.getId()).stream()
                .filter(b -> "CONFIRMED".equals(b.getStatus()))
                .toList();

        int soldSeats = confirmed.stream().mapToInt(Booking::getQuantity).sum();
        assertThat(after.getAvailableSeats()).isEqualTo(0);
        assertThat(soldSeats).isEqualTo(initialSeats);
        assertThat(after.getAvailableSeats() + soldSeats).isEqualTo(initialSeats);
        assertThat(confirmed).hasSize(5);
        assertThat(confirmed).allSatisfy(b -> assertThat(b.getPaymentRef()).isNotBlank());
    }

    @Test
    void datVeDongThoiDuGheLanThanhToanThatBaiTraDungMa402Va201() throws Exception {
        // Suất chiếu còn 30 ghế, giá 250.000 -> kể cả khi 6 request hợp lệ (12 ghế) đều thành công
        // vẫn còn 18 ghế (>= 5), nên cả 6 request vượt hạn mức đều phải trả chính xác 402 PAYMENT_FAILED
        int initialSeats = 30;
        Showtime showtime = createTestShowtime(250_000L, initialSeats);

        String validBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 2 }
                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId());
        String failPaymentBody = """
                { "customerId": %d, "showtimeId": %d, "quantity": 5 }
                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId());

        List<Callable<RequestResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            tasks.add(() -> performBooking("VALID", validBody));
            tasks.add(() -> performBooking("FAIL_PAYMENT", failPaymentBody));
        }

        List<RequestResult> results = executeMixedConcurrently(tasks);

        assertThat(results.stream().filter(r -> "VALID".equals(r.type())).toList())
                .allSatisfy(r -> assertThat(r.status()).isEqualTo(201));
        assertThat(results.stream().filter(r -> "FAIL_PAYMENT".equals(r.type())).toList())
                .allSatisfy(r -> {
                    assertThat(r.status()).isEqualTo(402);
                    assertThat(r.errorCode()).isEqualTo("PAYMENT_FAILED");
                });

        Showtime after = showtimeRepository.findById(showtime.getId()).orElseThrow();
        List<Booking> bookings = bookingRepository.findByShowtimeId(showtime.getId());
        int soldSeats = bookings.stream()
                .filter(b -> "CONFIRMED".equals(b.getStatus()))
                .mapToInt(Booking::getQuantity)
                .sum();

        assertThat(after.getAvailableSeats()).isEqualTo(18);
        assertThat(soldSeats).isEqualTo(12);
        assertThat(after.getAvailableSeats() + soldSeats).isEqualTo(initialSeats);
        assertThat(bookings).hasSize(6);
    }

    @Test
    void huyVeDongThoiChiHoanTraGheDungMotLan() throws Exception {
        Showtime showtime = createTestShowtime(80_000L, 10);

        MvcResult createResult = mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": %d, "showtimeId": %d, "quantity": 4 }
                                """.formatted(STANDARD_CUSTOMER_ID, showtime.getId())))
                .andExpect(status().isCreated())
                .andReturn();

        long bookingId = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asLong();
        assertThat(showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats()).isEqualTo(6);

        List<Integer> statuses = executeConcurrently(6, () -> mvc.perform(post("/api/bookings/{id}/cancel", bookingId))
                .andReturn()
                .getResponse()
                .getStatus());

        assertThat(statuses.stream().filter(s -> s == 200).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 409).count()).isEqualTo(5);
        assertThat(showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats()).isEqualTo(10);
    }

    private RequestResult performBooking(String type, String body) throws Exception {
        MvcResult result = mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
        int status = result.getResponse().getStatus();
        String errorCode = null;
        if (status >= 400) {
            JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
            if (json.has("error")) {
                errorCode = json.get("error").asText();
            }
        }
        return new RequestResult(type, status, errorCode);
    }

    private List<Integer> executeConcurrently(int threads, Callable<Integer> task) throws Exception {
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(task);
        }
        return executeMixedConcurrently(tasks);
    }

    private <T> List<T> executeMixedConcurrently(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return task.call();
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private record RequestResult(String type, int status, String errorCode) {
    }
}
