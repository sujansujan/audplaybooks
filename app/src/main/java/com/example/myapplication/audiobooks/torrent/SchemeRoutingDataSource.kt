package com.example.myapplication.audiobooks.torrent

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.example.myapplication.audiobooks.playback.ProgressiveFileDataSource

/**
 * Routes `vetro-torrent://` to [torrent], `vetro-file-stream://` to [progressive],
 * `http(s)://` to [cachedHttp], and local (`content://`, `file://`) to [local].
 */
@UnstableApi
class SchemeRoutingDataSource(
    private val local: DataSource,
    private val cachedHttp: DataSource,
    private val torrent: DataSource,
    private val progressive: DataSource? = null,
) : DataSource {
    constructor(regular: DataSource, torrent: DataSource) : this(regular, regular, torrent, null)

    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        local.addTransferListener(transferListener)
        if (cachedHttp !== local) cachedHttp.addTransferListener(transferListener)
        torrent.addTransferListener(transferListener)
        if (progressive != null && progressive !== local) progressive.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val scheme = dataSpec.uri.scheme?.lowercase()
        val target = when (scheme) {
            SCHEME -> torrent
            ProgressiveFileDataSource.SCHEME -> progressive ?: local
            "http", "https" -> cachedHttp
            else -> local
        }
        active = target
        return target.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(active) { "not opened" }.read(buffer, offset, length)

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders.orEmpty()

    override fun close() {
        try {
            active?.close()
        } finally {
            active = null
        }
    }

    class Factory(
        private val local: DataSource.Factory,
        private val cachedHttp: DataSource.Factory,
        private val torrent: DataSource.Factory,
        private val progressive: DataSource.Factory? = null,
    ) : DataSource.Factory {
        constructor(regular: DataSource.Factory, torrent: DataSource.Factory) : this(regular, regular, torrent, null)

        override fun createDataSource(): DataSource =
            SchemeRoutingDataSource(
                local.createDataSource(),
                cachedHttp.createDataSource(),
                torrent.createDataSource(),
                progressive?.createDataSource(),
            )
    }

    companion object {
        const val SCHEME = "vetro-torrent"

        fun trackUri(hash: String, fileIndex: Int): String = "$SCHEME://${hash.lowercase()}/$fileIndex"
    }
}
