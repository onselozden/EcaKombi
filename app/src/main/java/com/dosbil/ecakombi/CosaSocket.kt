package com.dosbil.ecakombi

import io.socket.client.Ack
import io.socket.client.IO
import io.socket.client.Socket
import io.socket.engineio.client.transports.WebSocket
import org.json.JSONObject

/**
 * Orijinal E.C.A. 4.3.0 uygulamasının yaptığı gibi Sails socket bağlantısı.
 * Eski (v1) termostatın anlık sıcaklık/nem/kombi durumu REST'te kayıtlı değil,
 * sadece bu socket üzerinden "endpoint" olayıyla geliyor.
 */
class CosaSocket(
    private val token: String,
    private val onUpdate: (endpointId: String, data: JSONObject) -> Unit,
    private val onLog: (String) -> Unit
) {
    private var socket: Socket? = null
    private val base = "https://kiwi.cosa.com.tr:443"
    @Volatile var endpointId: String? = null

    val connected get() = socket?.connected() == true

    fun connect() {
        if (socket != null) return
        val opts = IO.Options().apply {
            forceNew = true
            reconnection = true
            transports = arrayOf(WebSocket.NAME)
            query = "__sails_io_sdk_version=0.11.0&__sails_io_sdk_platform=android&__sails_io_sdk_language=java"
        }
        val s = IO.socket(base, opts)
        socket = s
        s.on(Socket.EVENT_CONNECT) { onLog("socket bağlandı"); subscribe() }
        s.on(Socket.EVENT_DISCONNECT) { onLog("socket koptu") }
        s.on(Socket.EVENT_CONNECT_ERROR) { a -> onLog("socket hata: ${a.firstOrNull()}") }
        s.on("endpoint") { a ->
            val j = a.firstOrNull() as? JSONObject ?: return@on
            onLog("olay: $j")
            if (j.optString("verb") == "updated") {
                val d = j.optJSONObject("data") ?: return@on
                onUpdate(j.optString("id"), d)
            }
        }
        s.connect()
    }

    fun disconnect() {
        socket?.off(); socket?.disconnect(); socket = null
    }

    private fun body(path: String, method: String, data: JSONObject = JSONObject()) = JSONObject()
        .put("headers", JSONObject()
            .put("authToken", token)
            .put("provider", "eca")
            .put("accept", "application/json, text/plain, */*")
            .put("content-type", "application/json;charset=utf-8"))
        .put("url", base + path)
        .put("method", method)
        .put("data", data)

    /** Orijinaldeki sıra: getEndpoints (get) → getEndpoint (post). Bu, socket'i cihaz odasına abone eder. */
    fun subscribe() {
        val s = socket ?: return
        s.emit("get", body("/api/endpoints/getEndpoints/", "get"), Ack { a ->
            val b = (a.firstOrNull() as? JSONObject)?.optJSONObject("body")
            onLog("getEndpoints: ${b?.toString()?.take(300)}")
            val id = endpointId ?: b?.optJSONArray("endpoints")?.optJSONObject(0)?.optString("id")
            if (id != null) getEndpoint(id)
        })
    }

    fun getEndpoint(id: String) {
        val s = socket ?: return
        s.emit("post", body("/api/endpoints/getEndpoint/", "get", JSONObject().put("endpoint", id)), Ack { a ->
            val b = (a.firstOrNull() as? JSONObject)?.optJSONObject("body")
            val e = b?.optJSONObject("endpoint")
            onLog("getEndpoint(socket): ${b?.toString()?.take(300)}")
            if (e != null) onUpdate(id, e)
        })
    }

    /** Komutları da orijinal gibi socket'ten gönder (REST de yedek olarak duruyor). */
    fun post(path: String, data: JSONObject, done: (JSONObject?) -> Unit) {
        val s = socket
        if (s == null || !s.connected()) { done(null); return }
        s.emit("post", body(path, "post", data), Ack { a ->
            done((a.firstOrNull() as? JSONObject)?.optJSONObject("body"))
        })
    }
}
