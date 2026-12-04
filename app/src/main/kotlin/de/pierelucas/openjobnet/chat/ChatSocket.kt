package de.pierelucas.openjobnet.chat

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Same OkHttp client as [de.pierelucas.openjobnet.api.JobnetClient], with read timeout cleared.
 * A 30 s read timeout would drop an idle chat. Protocol header from el3.n.
 * Bearer from the HTTP interceptor on that socket client.
 */
class ChatSocket(http: OkHttpClient) {
    private val http = http.newBuilder()
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()
    // Written on the main thread, read from OkHttp's listener thread.
    @Volatile
    private var socket: WebSocket? = null

    var onText: (String) -> Unit = {}
    var onClosed: () -> Unit = {}

    fun connect(applicantId: Int, token: String) {
        close()
        val request = Request.Builder()
            .url(chatSocketUrl(applicantId))
            .header("Sec-WebSocket-Protocol", "android")
            .header("Authorization", "Bearer $token")
            .build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.isNotEmpty()) onText(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                // Answer the server's close frame; otherwise the socket hangs until timeout.
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket === webSocket) onClosed()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (socket === webSocket) onClosed()
            }

            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(chatTokenFrame(token))
            }
        })
    }

    fun send(text: String): Boolean = socket?.send(text) == true

    fun close() {
        socket?.close(1000, null)
        socket = null
    }
}
