-- I2. Suất chiếu phim hành động từ 04/12 đến 06/12 (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;

select m.title, r.name as room_name, st.start_time from showtimes st
join movies m on st.movie_id = m.id
join rooms r on st.room_id = r.id
where m.genre = 'ACTION' and st.start_time between '2026-12-04 00:00:00' and '2026-12-06 23:59:59'
order by st.start_time asc, room_name asc;