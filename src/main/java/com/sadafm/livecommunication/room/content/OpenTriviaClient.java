package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.dto.response.OpenTriviaResponse;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.client.annotation.Client;

@Client(id = "open-trivia")
public interface OpenTriviaClient {
    @Get("/api.php")
    OpenTriviaResponse questions(@QueryValue int amount, @QueryValue String type, @QueryValue String encode);
}
