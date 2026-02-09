package com.example.iamap.offline

import fi.iki.elonen.NanoHTTPD

class LocalTileServer(
    private val listenPort: Int,
    private val packManager: PackManager
) : NanoHTTPD(listenPort) {

    fun port(): Int = listenPort

    fun startServer() {
        start(SOCKET_READ_TIMEOUT, false)
    }

    override fun serve(session: IHTTPSession): Response {
        val path = session.uri
        val parts = path.trim('/').split('/')
        if (parts.size != 4 || parts[0] != "os") {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "not found")
        }

        val z = parts[1].toIntOrNull()
        val x = parts[2].toIntOrNull()
        val y = parts[3].removeSuffix(".png").toIntOrNull()
        if (z == null || x == null || y == null) {
            return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "bad request")
        }

        val tileData = packManager.getBestTile(z, x, y)
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "missing")

        return newFixedLengthResponse(Response.Status.OK, "image/png", tileData.inputStream(), tileData.size.toLong())
    }
}
