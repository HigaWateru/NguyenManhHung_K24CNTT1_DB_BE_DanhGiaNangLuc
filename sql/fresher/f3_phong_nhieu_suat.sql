-- F3. Phòng có nhiều suất chiếu (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;

select r.name as room_name, count(st.id) as showtime_count,
       count(st.available_seats) as available_seats_count from showtimes st
join rooms r on st.room_id = r.id
group by r.name
having count(st.id) > 3
order by showtime_count desc, room_name asc;