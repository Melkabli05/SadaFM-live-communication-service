package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.dto.response.TatoebaSentenceDetailResponse;
import com.sadafm.livecommunication.room.dto.response.TatoebaSentenceResponse;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.client.annotation.Client;

@Client(id = "tatoeba")
public interface TatoebaClient {
    @Get("/v1/sentences/{id}")
    TatoebaSentenceDetailResponse sentence(@PathVariable long id);

    @Get("/v1/sentences")
    TatoebaSentenceResponse sentences(@QueryValue String lang, @QueryValue("is_unapproved") String unapproved,
                                      @QueryValue("is_orphan") String orphan, @QueryValue String sort,
                                      @QueryValue int limit);
}
