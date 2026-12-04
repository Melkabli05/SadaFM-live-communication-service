package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.dto.response.WikipediaSummaryResponse;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Header;
import io.micronaut.http.client.annotation.Client;

@Client(id = "wikipedia")
@Header(name = "User-Agent", value = "JTalk/1.0 (https://jtalk-mocha.vercel.app)")
public interface WikipediaClient {
    @Get("/api/rest_v1/page/random/summary")
    WikipediaSummaryResponse randomSummary();
}
