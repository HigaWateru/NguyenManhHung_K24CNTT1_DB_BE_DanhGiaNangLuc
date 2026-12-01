package vn.rikkei.cinemabox.showtime.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import vn.rikkei.cinemabox.showtime.Showtime;

import java.time.LocalDateTime;

public class ShowtimeResponse {
    private Long id;
    private String roomName;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss")
    private LocalDateTime startTime;
    private Long price;

    private Integer availableSeats;


    public ShowtimeResponse(Long id, String roomName, LocalDateTime startTime, Long price, Integer availableSeats) {
        this.id = id;
        this.roomName = roomName;
        this.startTime = startTime;
        this.price = price;
        this.availableSeats = availableSeats;
    }

    public static ShowtimeResponse from(Showtime s) {
        return new ShowtimeResponse(
            s.getId(),
            s.getMovie().getTitle(),
            s.getStartTime(),
            s.getPrice(),
            s.getAvailableSeats()
        );
    }
}
