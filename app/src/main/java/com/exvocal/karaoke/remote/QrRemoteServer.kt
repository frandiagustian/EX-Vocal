package com.exvocal.karaoke.remote

import com.exvocal.karaoke.data.KaraokeRepository
import com.exvocal.karaoke.model.Song
import com.exvocal.karaoke.model.SongSource
import com.exvocal.karaoke.youtube.YouTubeKaraokeSearch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.random.Random

object QrRemoteServer {

    const val PORT = 8899
    val roomCode: String = Random.nextInt(10000, 99999).toString()

    interface RemoteCommandListener {
        fun onRemotePlaySong(song: Song)
        fun onRemoteControl(command: String)
    }

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listener: RemoteCommandListener? = null
    private val cachedSearchResults = mutableMapOf<String, Song>()

    fun setListener(l: RemoteCommandListener?) {
        listener = l
    }

    fun getRemoteUrl(): String {
        val ip = getLocalIpAddress() ?: "127.0.0.1"
        return "http://$ip:$PORT/?room=$roomCode"
    }

    fun start() {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch {
            try {
                val ss = ServerSocket(PORT).apply { reuseAddress = true }
                serverSocket = ss
                while (!ss.isClosed) {
                    val client = ss.accept()
                    launch { handleClient(client) }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun stop() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverJob?.cancel()
        serverJob = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            try {
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                val fullPath = parts[1]
                val path = fullPath.substringBefore("?")
                val queryStr = fullPath.substringAfter("?", "")
                val params = parseQueryParams(queryStr)

                // Drain headers
                var contentLength = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                }

                var bodyStr = ""
                if (method == "POST" && contentLength > 0) {
                    val buf = CharArray(contentLength)
                    val read = reader.read(buf, 0, contentLength)
                    if (read > 0) bodyStr = String(buf, 0, read)
                }

                when (path) {
                    "/" -> sendResponse(s.getOutputStream(), 200, "text/html; charset=utf-8", buildMobileWebHtml())
                    "/api/status" -> {
                        val json = JSONObject().apply {
                            put("room", roomCode)
                            put("nowPlaying", KaraokeRepository.currentPlayingSong?.title ?: "Standby")
                            val qArr = JSONArray()
                            KaraokeRepository.getQueue().forEach { song ->
                                qArr.put(JSONObject().apply {
                                    put("id", song.id)
                                    put("title", song.title)
                                    put("artist", song.artist)
                                    put("duration", song.durationText)
                                })
                            }
                            put("queue", qArr)
                        }
                        sendResponse(s.getOutputStream(), 200, "application/json", json.toString())
                    }
                    "/api/search" -> {
                        val q = params["q"].orEmpty()
                        val songs = runBlocking { YouTubeKaraokeSearch.search(q, 15) }
                        songs.forEach { cachedSearchResults[it.id] = it }
                        val arr = JSONArray()
                        songs.forEach { song ->
                            arr.put(JSONObject().apply {
                                put("id", song.id)
                                put("title", song.title)
                                put("artist", song.artist)
                                put("duration", song.durationText)
                                put("videoId", song.youtubeVideoId.orEmpty())
                            })
                        }
                        sendResponse(s.getOutputStream(), 200, "application/json", arr.toString())
                    }
                    "/api/play" -> {
                        val id = params["id"] ?: JSONObject(bodyStr.ifBlank { "{}" }).optString("id")
                        val song = cachedSearchResults[id] ?: songFromJson(bodyStr)
                        if (song != null) {
                            listener?.onRemotePlaySong(song)
                            sendResponse(s.getOutputStream(), 200, "application/json", """{"ok":true}""")
                        } else {
                            sendResponse(s.getOutputStream(), 404, "application/json", """{"ok":false}""")
                        }
                    }
                    "/api/queue/add" -> {
                        val id = params["id"] ?: JSONObject(bodyStr.ifBlank { "{}" }).optString("id")
                        val song = cachedSearchResults[id] ?: songFromJson(bodyStr)
                        if (song != null) {
                            KaraokeRepository.addToQueue(song)
                            sendResponse(s.getOutputStream(), 200, "application/json", """{"ok":true}""")
                        } else {
                            sendResponse(s.getOutputStream(), 404, "application/json", """{"ok":false}""")
                        }
                    }
                    "/api/queue/remove" -> {
                        val idx = params["index"]?.toIntOrNull() ?: -1
                        KaraokeRepository.removeFromQueue(idx)
                        sendResponse(s.getOutputStream(), 200, "application/json", """{"ok":true}""")
                    }
                    "/api/queue/clear" -> {
                        KaraokeRepository.clearQueue()
                        sendResponse(s.getOutputStream(), 200, "application/json", """{"ok":true}""")
                    }
                    "/api/control" -> {
                        val cmd = params["cmd"].orEmpty()
                        listener?.onRemoteControl(cmd)
                        sendResponse(s.getOutputStream(), 200, "application/json", """{"ok":true}""")
                    }
                    else -> sendResponse(s.getOutputStream(), 404, "text/plain", "Not Found")
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun songFromJson(body: String): Song? {
        if (body.isBlank()) return null
        return try {
            val obj = JSONObject(body)
            val videoId = obj.optString("videoId", "")
            if (videoId.isBlank()) return null
            Song(
                id = obj.optString("id", "yt_$videoId"),
                title = obj.optString("title", "Karaoke"),
                artist = obj.optString("artist", "YouTube"),
                mediaUri = "https://www.youtube.com/watch?v=$videoId",
                youtubeVideoId = videoId,
                durationText = obj.optString("duration", ""),
                source = SongSource.YOUTUBE,
                badge = "YOUTUBE"
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in query.split("&")) {
            val idx = pair.indexOf("=")
            if (idx > 0) {
                val key = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val value = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                map[key] = value
            }
        }
        return map
    }

    private fun sendResponse(out: OutputStream, status: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status OK\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun getLocalIpAddress(): String? {
        return try {
            val candidates = mutableListOf<String>()
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        candidates.add(ip)
                    }
                }
            }
            candidates.firstOrNull { it.startsWith("192.168.") }
                ?: candidates.firstOrNull { it.startsWith("10.") }
                ?: candidates.firstOrNull { it.startsWith("172.") }
                ?: candidates.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun buildMobileWebHtml(): String = """
<!DOCTYPE html>
<html lang="id">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Ex-Vocal QR Remote</title>
<style>
*{box-sizing:border-box;font-family:system-ui,-apple-system,sans-serif}
body{margin:0;background:#0A0B1A;color:#F8FAFC;padding:16px}
.hdr{display:flex;justify-content:space-between;align-items:center;margin-bottom:14px}
.title{font-size:20px;font-weight:800;background:linear-gradient(90deg,#A855F7,#EC4899);-webkit-background-clip:text;-webkit-text-fill-color:transparent}
.badge{background:#1E2246;padding:4px 10px;border-radius:99px;font-size:12px;color:#00E5FF}
.search-box{display:flex;gap:8px;margin-bottom:14px}
input{flex:1;padding:12px;border-radius:12px;border:1px solid #2A2F5A;background:#171A36;color:#fff;font-size:15px}
button{border:none;border-radius:12px;padding:10px 14px;color:#fff;font-weight:700;cursor:pointer;background:linear-gradient(90deg,#7C3AED,#EC4899)}
.ctrl-grid{display:grid;grid-template-columns:repeat(4,1fr);gap:8px;margin-bottom:16px}
.ctrl-btn{background:#171A36;border:1px solid #2A2F5A;padding:10px 6px;font-size:12px;border-radius:10px}
.card{background:#171A36;border:1px solid #2A2F5A;border-radius:12px;padding:12px;margin-bottom:10px;display:flex;justify-content:space-between;align-items:center;gap:10px}
.song-info{flex:1;min-width:0}
.song-title{font-weight:700;font-size:14px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.song-sub{font-size:12px;color:#94A3B8;margin-top:2px}
.actions{display:flex;gap:6px}
.btn-sm{padding:8px 10px;font-size:12px;border-radius:8px}
.btn-q{background:#252A54;border:1px solid #7C3AED}
h3{font-size:15px;margin:14px 0 8px;color:#CBD5E1}
</style>
</head>
<body>
<div class="hdr">
  <div class="title">EX-VOCAL REMOTE</div>
  <div class="badge" id="nowPlaying">Standby</div>
</div>
<div class="search-box">
  <input id="q" placeholder="Ketik lagu/artis (cth: Rhoma Irama)..." onkeydown="if(event.key==='Enter')doSearch()">
  <button onclick="doSearch()">Cari</button>
</div>
<div class="ctrl-grid">
  <button class="ctrl-btn" onclick="ctrl('play_pause')">Play/Pause</button>
  <button class="ctrl-btn" onclick="ctrl('next')">Next</button>
  <button class="ctrl-btn" onclick="ctrl('replay')">Ulangi</button>
  <button class="ctrl-btn" onclick="ctrl('toggle_queue')">Antrian</button>
</div>
<div id="results"></div>
<h3>Antrian Putar (<span id="qCount">0</span>)</h3>
<div id="queueList"></div>
<script>
async function doSearch(){
  const q=document.getElementById('q').value.trim();
  if(!q)return;
  document.getElementById('results').innerHTML='<div style="color:#94A3B8;font-size:13px">Mencari Karaoke '+q+'...</div>';
  const r=await fetch('/api/search?q='+encodeURIComponent(q));
  const data=await r.json();
  document.getElementById('results').innerHTML=data.map(s=>`
    <div class="card">
      <div class="song-info">
        <div class="song-title">${'$'}{esc(s.title)}</div>
        <div class="song-sub">${'$'}{esc(s.artist)} • ${'$'}{esc(s.duration)}</div>
      </div>
      <div class="actions">
        <button class="btn-sm" onclick="play('${'$'}{s.id}')">Putar</button>
        <button class="btn-sm btn-q" onclick="addQ('${'$'}{s.id}')">+Antri</button>
      </div>
    </div>`).join('');
}
async function play(id){await fetch('/api/play?id='+encodeURIComponent(id),{method:'POST'});refresh();}
async function addQ(id){await fetch('/api/queue/add?id='+encodeURIComponent(id),{method:'POST'});refresh();}
async function remQ(i){await fetch('/api/queue/remove?index='+i,{method:'POST'});refresh();}
async function ctrl(c){await fetch('/api/control?cmd='+c,{method:'POST'});setTimeout(refresh,300);}
async function refresh(){
  try{
    const r=await fetch('/api/status');
    const d=await r.json();
    document.getElementById('nowPlaying').innerText=d.nowPlaying;
    document.getElementById('qCount').innerText=d.queue.length;
    document.getElementById('queueList').innerHTML=d.queue.length?d.queue.map((s,i)=>`
      <div class="card">
        <div class="song-info"><div class="song-title">#${'$'}{i+1} ${'$'}{esc(s.title)}</div><div class="song-sub">${'$'}{esc(s.artist)}</div></div>
        <button class="btn-sm btn-q" onclick="remQ(${'$'}{i})">Hapus</button>
      </div>`).join(''):'<div style="color:#64748B;font-size:13px">Antrian masih kosong.</div>';
  }catch(e){}
}
function esc(s){return (s||'').replace(/[&<>"']/g,m=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[m]));}
refresh();setInterval(refresh,3000);
</script>
</body>
</html>
    """.trimIndent()
}
