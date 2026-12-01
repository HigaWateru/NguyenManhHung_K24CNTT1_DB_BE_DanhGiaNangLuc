package vn.rikkei.cinemabox.movie;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import vn.rikkei.cinemabox.showtime.Showtime;

public interface MovieRepository extends JpaRepository<Movie, Long> {
    List<Movie> findByGenreOrderByTitleAsc(String genre);

    @Query("SELECT st FROM Showtime st WHERE st.movie.id = :movieId ORDER BY st.startTime ASC")
    List<Showtime> findShowtimesByMovieId(Long movieId);
}
