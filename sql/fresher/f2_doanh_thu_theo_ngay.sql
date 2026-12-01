-- F2. Doanh thu theo ngày chiếu (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;

select st.start_time, sum(b.quantity * m.price) as revenue from bookings b
join showtimes st on b.showtime_id = st.id
join movies m on st.movie_id = m.id
where b.status = 'CONFIRMED'
group by st.start_time
order by st.start_time asc;