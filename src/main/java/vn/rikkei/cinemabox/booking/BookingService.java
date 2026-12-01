package vn.rikkei.cinemabox.booking;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.payment.PaymentGateway;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@Service
public class BookingService {

    public static final String STATUS_CONFIRMED = "CONFIRMED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    private final BookingRepository bookingRepository;
    private final CustomerRepository customerRepository;
    private final ShowtimeRepository showtimeRepository;
    private final PaymentGateway paymentGateway;

    public BookingService(BookingRepository bookingRepository,
                          CustomerRepository customerRepository,
                          ShowtimeRepository showtimeRepository,
                          PaymentGateway paymentGateway) {
        this.bookingRepository = bookingRepository;
        this.customerRepository = customerRepository;
        this.showtimeRepository = showtimeRepository;
        this.paymentGateway = paymentGateway;
    }

    /**
     * Đặt vé với khoá bi quan (SELECT ... FOR UPDATE) trên dòng showtime tương ứng.
     * Khi cổng thanh toán ném PaymentFailedException (RuntimeException), transaction tự động rollback:
     * số ghế còn trống trở về nguyên trạng và không lưu bản ghi booking nào.
     */
    @Transactional(rollbackFor = Exception.class)
    public BookingResponse createBooking(BookingRequest request) {
        Customer customer = customerRepository.findById(request.customerId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy khách hàng id=" + request.customerId()));

        Showtime showtime = showtimeRepository.findByIdForUpdate(request.showtimeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy suất chiếu id=" + request.showtimeId()));

        int quantity = request.quantity();
        if (showtime.getAvailableSeats() < quantity) {
            throw new NotEnoughSeatsException(
                    "Suất chiếu id=" + showtime.getId() + " chỉ còn "
                            + showtime.getAvailableSeats() + " ghế, không đủ " + quantity + " ghế");
        }

        long totalAmount = calculateTotalAmount(showtime.getPrice(), quantity, customer.getMemberLevel());

        // Trừ ghế trước trong cùng transaction (được bảo vệ bởi FOR UPDATE và CHECK available_seats >= 0).
        // Nếu paymentGateway.charge ném PaymentFailedException, toàn bộ transaction sẽ rollback.
        showtime.setAvailableSeats(showtime.getAvailableSeats() - quantity);
        showtimeRepository.saveAndFlush(showtime);

        String paymentRef = paymentGateway.charge(customer.getId(), totalAmount);

        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setShowtime(showtime);
        booking.setQuantity(quantity);
        booking.setTotalAmount(totalAmount);
        booking.setStatus(STATUS_CONFIRMED);
        booking.setPaymentRef(paymentRef);

        Booking saved = bookingRepository.saveAndFlush(booking);
        return BookingResponse.from(saved);
    }

    /**
     * Huỷ vé CONFIRMED: khoá dòng booking trước để chống huỷ trùng đồng thời,
     * sau đó khoá dòng showtime để hoàn trả ghế an toàn.
     */
    @Transactional(rollbackFor = Exception.class)
    public BookingResponse cancelBooking(Long bookingId) {
        Booking booking = bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy vé id=" + bookingId));

        if (!STATUS_CONFIRMED.equals(booking.getStatus())) {
            throw new InvalidBookingStateException(
                    "Chỉ có thể huỷ vé ở trạng thái CONFIRMED, trạng thái hiện tại: " + booking.getStatus());
        }

        Showtime showtime = showtimeRepository.findByIdForUpdate(booking.getShowtime().getId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy suất chiếu id=" + booking.getShowtime().getId()));

        booking.setStatus(STATUS_CANCELLED);
        showtime.setAvailableSeats(showtime.getAvailableSeats() + booking.getQuantity());

        showtimeRepository.save(showtime);
        Booking saved = bookingRepository.saveAndFlush(booking);
        return BookingResponse.from(saved);
    }

    private long calculateTotalAmount(long unitPrice, int quantity, String memberLevel) {
        long subtotal = Math.multiplyExact(unitPrice, quantity);
        if ("GOLD".equalsIgnoreCase(memberLevel)) {
            // Giảm 5%, làm tròn xuống tới đồng bằng chia nguyên để tránh sai số dấu phẩy động
            return (subtotal * 95L) / 100L;
        }
        return subtotal;
    }
}
