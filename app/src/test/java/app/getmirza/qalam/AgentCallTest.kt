package app.getmirza.qalam

import android.util.Base64
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/** A 404 costs the user the conversation with Mirza, so only the agent's own «no agent» counts as one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AgentCallTest {
    private var said = ""
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x -> val b = said.toByteArray(); x.sendResponseHeaders(404, b.size.toLong()); x.responseBody.use { it.write(b) } }
        start()
    }

    @After fun stop() { server.stop(0); AppIdentity.agentUrl = "" }

    private fun code(body: String): Int {
        said = body
        AppIdentity.agentUrl = "http://127.0.0.1:${server.address.port}"
        val claims = Base64.encodeToString("""{"exp":${System.currentTimeMillis() / 1000 + 3600}}""".toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val prefs = Prefs(RuntimeEnvironment.getApplication()).apply { accessToken = "h.$claims.s" }
        return (runCatching { MirzaApi(prefs).agentCall("GET", "/feed?since=0") }.exceptionOrNull() as ApiException).code
    }

    @Test fun `only the agent can say there is no agent`() {
        assertEquals(404, code("""{"detail":"No agent for this account"}"""))
        assertEquals(503, code("404 page not found\n")) // the proxy, while the agent's server restarts
    }
}
