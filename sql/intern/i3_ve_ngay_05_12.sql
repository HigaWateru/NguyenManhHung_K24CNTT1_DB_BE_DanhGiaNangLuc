-- I3. Vé đã xác nhận của các suất ngày 05/12/2026 (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;

select b.id as booking_id, c.full_name, m.title, st.start_time, b.quantity from bookings b
join customers c on b.customer_id = c.id
join showtimes st on b.showtime_id = st.id
join movies m on st.movie_id = m.id
where b.status = 'CONFIRMED' and st.start_time between '2026-12-05 00:00:00' and '2026-12-05 23:59:59'
order by st.start_time asc, booking_id asc;