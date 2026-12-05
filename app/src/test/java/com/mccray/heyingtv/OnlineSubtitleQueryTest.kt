package com.mccray.heyingtv

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineSubtitleQueryTest {
    @Test fun missingEpisodeIdentityCanBeRetriedAfterATemporaryMetadataFailure() = runBlocking<Unit> {
        MockWebServer().use { server ->
            val client = EmbyClient.restore(EmbySession(server.url("/emby/"), "user", "fixture"), "test", "Test TV")
            val episode = EmbyItem("episode", "Episode title", 0, EmbyKind.EPISODE)
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("""{"SeriesName":"A Show","ParentIndexNumber":1,"IndexNumber":2}"""))

            val failure = runCatching { client.onlineSubtitleQuery(episode) }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertEquals(OnlineSubtitleQuery("A Show", season = 1, episode = 2), client.onlineSubtitleQuery(episode))
        }
    }
}
