package com.example.motonav

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5.3 新增）
 *
 * 骑行轨迹云端备份（GitHub 私有仓库）：
 * - 云端布局：仓库里 tracks/<id>.jsonl，一条轨迹一个文件（格式与本地完全一致），文件不可变
 *   → 两台手机并发上传不冲突；双向同步 = 两边按 id 取并集
 * - 拉取：Git Trees API 列出 tracks/ 下的文件；本地没有、且没被本地删过（tombstone）的按 blob sha 下载，
 *   校验解析后写入本地并重算摘要。两边同 id 内容不同：保留本地，不覆盖
 * - 上传：本地有、云端没有的。普通文件（≤900KB）走 Contents API；更大的走 Git Data API（blob/tree/commit/ref）
 * - 删除：本地删除只记 tombstone，不删云端；「从云端恢复」清空 tombstone 后把云端全部拉回
 * - 认证：细粒度 PAT（只给这个仓库 Contents 读写），存 SharedPreferences("track_sync")，不打印、不显示全文
 * - 只允许私有仓库（轨迹包含家庭/公司位置）；公开仓库直接拒绝
 * - 所有网络请求都在单线程后台 Executor 里跑，状态 @Volatile 供界面轮询
 */
object TrackSync {
    private const val PREFS = "track_sync"
    private const val K_TOKEN = "token"
    private const val K_REPO = "repo"
    private const val K_BRANCH = "branch"
    private const val K_DEFB = "default_branch"
    private const val K_AUTO = "auto"
    private const val K_LAST = "lastSync"
    private const val K_RESULT = "lastResult"
    private const val DIR = "tracks"
    private const val API = "https://api.github.com"
    private const val CONTENTS_LIMIT = 900 * 1024
    private const val SYNC_INTERVAL_MS = 5 * 60_000L

    // ---- 给界面看的实时状态 ----
    @Volatile var status = ""; private set               // 当前动作提示
    @Volatile var syncing = false; private set
    @Volatile var lastSyncAt = 0L; private set
    @Volatile var lastResult = ""; private set
    @Volatile var lastError = ""; private set
    @Volatile var pending = 0; private set               // 待上传条数
    @Volatile var uploadedTotal = 0; private set
    @Volatile var downloadedTotal = 0; private set

    private var appCtx: Context? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "track-sync").apply { isDaemon = true } }
    private val busy = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())
    private var timerOn = false
    private val timer = object : Runnable {
        override fun run() {
            val c = appCtx ?: return
            if (configured(c) && auto(c)) requestSync(c, "定时")
            if (timerOn) main.postDelayed(this, SYNC_INTERVAL_MS)
        }
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun token(c: Context): String = prefs(c).getString(K_TOKEN, "").orEmpty()
    fun repo(c: Context): String = prefs(c).getString(K_REPO, "").orEmpty()
    fun branch(c: Context): String = prefs(c).getString(K_BRANCH, "main").orEmpty().ifEmpty { "main" }
    fun auto(c: Context): Boolean = prefs(c).getBoolean(K_AUTO, true)
    fun setAuto(c: Context, on: Boolean) { prefs(c).edit().putBoolean(K_AUTO, on).apply() }
    fun configured(c: Context): Boolean = token(c).isNotEmpty() && repo(c).contains("/")

    /** 读回上次同步时间 / 结果（启动时调，界面直接显示） */
    fun loadState(c: Context) {
        lastSyncAt = prefs(c).getLong(K_LAST, 0L)
        lastResult = prefs(c).getString(K_RESULT, "").orEmpty()
    }

    // ---- 生命周期 ----

    /** NavService.onCreate 调用：稍后同步一次，之后每 5 分钟同步一次 */
    fun init(c: Context) {
        appCtx = c.applicationContext
        loadState(c.applicationContext)
        if (timerOn) return
        timerOn = true
        main.postDelayed(timer, 1500)
    }

    /** NavService.onDestroy 调用 */
    fun shutdown() {
        timerOn = false
        main.removeCallbacks(timer)
    }

    /** 本地刚存完一条轨迹：自动上传（异步入队） */
    fun requestUpload() {
        val c = appCtx ?: return
        if (!configured(c) || !auto(c)) return
        requestSync(c, "自动")
    }

    /** 排队一次同步（单线程，前一次没完就顺延，不会并发） */
    fun requestSync(c: Context, reason: String) {
        if (!configured(c)) return
        io.execute { runSync(c.applicationContext, reason) }
    }

    /** 从云端恢复：清掉本地删除记录（tombstone），然后把云端所有轨迹拉回来 */
    fun restoreAll(c: Context) {
        if (!configured(c)) return
        io.execute {
            TrackStore.clearTombstones(c.applicationContext)
            runSync(c.applicationContext, "恢复")
        }
    }

    /**
     * 测试连接并保存：校验 token、仓库存在、仓库是私有的，读取默认分支。
     * 阻塞，须在后台线程调用。成功返回 null（配置已保存、status 里有成功提示），失败返回错误提示。
     */
    fun testAndSave(c: Context, repoIn: String, branchIn: String, tokenIn: String): String? {
        val repo = repoIn.trim().trim('/')
        val tok = tokenIn.trim()
        if (!repo.contains("/") || repo.split("/").any { it.isEmpty() }) return "仓库格式应为 owner/repo"
        if (tok.isEmpty()) return "请先填写 GitHub Token"
        val r = Http("GET", "$API/repos/$repo", tok).send()
        if (r.code == 401) return "Token 无效或已过期（HTTP 401）"
        if (r.code == 404) return "仓库不存在，或 Token 没有该仓库权限（HTTP 404）"
        if (r.code != 200) return "请求失败（HTTP ${r.code}）"
        val o = try { JSONObject(r.body) } catch (_: Exception) { return "返回内容解析失败" }
        if (!o.optBoolean("private", false)) {
            return "这是公开仓库，拒绝同步：轨迹包含家庭、公司等位置信息，请在 GitHub 上把仓库设为 Private"
        }
        val defBranch = o.optString("default_branch", "main").ifEmpty { "main" }
        val br = branchIn.trim().ifEmpty { defBranch }
        prefs(c).edit()
            .putString(K_TOKEN, tok).putString(K_REPO, repo)
            .putString(K_BRANCH, br).putString(K_DEFB, defBranch).apply()
        status = "连接成功并已保存（默认分支 $defBranch，当前同步分支 $br）"
        return null
    }

    // ---- 同步 ----

    private fun runSync(c: Context, reason: String) {
        if (!busy.compareAndSet(false, true)) return
        syncing = true
        lastError = ""
        status = "正在同步（$reason）…"
        try {
            val tok = token(c)
            val repo = repo(c)
            val br = branch(c)

            // 1. 列出云端 tracks/ 下的文件
            val remote = HashMap<String, String>()       // id -> blob sha
            val tree = Http("GET", "$API/repos/$repo/git/trees/${enc(br)}?recursive=1", tok).send()
            var emptyRepo = false
            when (tree.code) {
                200 -> {
                    val arr = JSONObject(tree.body).optJSONArray("tree")
                    if (arr != null) for (i in 0 until arr.length()) {
                        val e = arr.optJSONObject(i) ?: continue
                        if (e.optString("type") != "blob") continue
                        val path = e.optString("path")
                        if (path.startsWith("$DIR/") && path.endsWith(".jsonl")) {
                            val id = path.removePrefix("$DIR/").removeSuffix(".jsonl")
                            if (id.isNotEmpty() && !id.contains('/')) remote[id] = e.optString("sha")
                        }
                    }
                }
                409, 404 -> emptyRepo = true              // 409 = 仓库还是空的；404 = 这个分支还没建过
                else -> throw IllegalStateException(httpErr("列目录", tree.code))
            }
            val defBranch = prefs(c).getString(K_DEFB, "").orEmpty()
            if (emptyRepo && defBranch.isNotEmpty() && br != defBranch) {
                throw IllegalStateException("仓库还是空的，分支只能用默认分支 $defBranch（请把分支留空）")
            }

            // 2. 拉取：云端有、本地没有、也没被本地删除过的
            val localIds = TrackStore.listSummaries(c).map { it.id }.toHashSet()
            val tombs = TrackStore.tombstones(c)
            var added = 0
            for ((id, sha) in remote) {
                if (localIds.contains(id) || tombs.contains(id)) continue
                val blob = Http("GET", "$API/repos/$repo/git/blobs/$sha", tok).raw().send()
                if (blob.code != 200) { lastError = httpErr("下载 $id", blob.code); continue }
                val s = TrackStore.importTrackFile(c, id, blob.bytes)
                if (s == null) { lastError = "轨迹 $id 解析失败，已跳过"; continue }
                added++
            }

            // 3. 上传：本地有、云端没有的
            val uploaded = HashSet<String>()
            var firstOnEmpty = emptyRepo
            for (id in TrackStore.listSummaries(c).map { it.id }) {
                if (remote.containsKey(id)) continue
                val f = File(TrackStore.dir(c), "$id.jsonl")
                if (!f.exists()) continue
                val bytes = try { f.readBytes() } catch (_: Exception) { continue }
                val err = uploadOne(repo, br, id, bytes, tok, firstOnEmpty)
                if (err != null) { lastError = err; continue }
                uploaded.add(id)
                firstOnEmpty = false                      // 第一条在空仓库里建出分支了
            }

            // 4. 统计
            val nowLocal = TrackStore.listSummaries(c).map { it.id }
            pending = nowLocal.count { !remote.containsKey(it) && !uploaded.contains(it) }
            uploadedTotal += uploaded.size
            downloadedTotal += added
            lastSyncAt = System.currentTimeMillis()
            lastResult = "上传 ${uploaded.size} 条，下载 $added 条" + (if (lastError.isNotEmpty()) "（有失败）" else "")
            prefs(c).edit().putLong(K_LAST, lastSyncAt).putString(K_RESULT, lastResult).apply()
            status = "同步完成：$lastResult"
        } catch (e: Exception) {
            lastError = e.message ?: "网络错误"
            status = "同步失败：$lastError"
        } finally {
            syncing = false
            busy.set(false)
        }
    }

    /** 上传一条轨迹；成功返回 null，失败返回错误文字 */
    private fun uploadOne(repo: String, br: String, id: String, bytes: ByteArray, tok: String, emptyRepo: Boolean): String? {
        if (bytes.size > CONTENTS_LIMIT) return uploadViaGitData(repo, br, id, bytes, tok)
        val body = JSONObject().apply {
            put("message", "MotoNav: add track $id")
            put("content", Base64.encodeToString(bytes, Base64.NO_WRAP))
            if (!emptyRepo) put("branch", br)             // 空仓库：分支还不存在，不能带 branch
        }
        val r = Http("PUT", "$API/repos/$repo/contents/$DIR/${enc(id)}.jsonl", tok).json(body).send()
        if (r.code == 200 || r.code == 201) return null
        return httpErr("上传 $id", r.code)
    }

    /** 大文件（>900KB）走 Git Data API：blob → tree → commit → 更新分支（422 非快进重试） */
    private fun uploadViaGitData(repo: String, br: String, id: String, bytes: ByteArray, tok: String): String? {
        for (attempt in 1..3) {
            val blobBody = JSONObject().put("content", Base64.encodeToString(bytes, Base64.NO_WRAP)).put("encoding", "base64")
            val b = Http("POST", "$API/repos/$repo/git/blobs", tok).json(blobBody).send()
            if (b.code != 201) return httpErr("上传 $id（blob）", b.code)
            val blobSha = JSONObject(b.body).optString("sha")
            val ref = Http("GET", "$API/repos/$repo/git/ref/heads/${enc(br)}", tok).send()
            if (ref.code != 200) return httpErr("读取分支 $br", ref.code)
            val commitSha = JSONObject(ref.body).optJSONObject("object")?.optString("sha").orEmpty()
            if (commitSha.isEmpty()) return "读取分支失败"
            val commit = Http("GET", "$API/repos/$repo/git/commits/$commitSha", tok).send()
            if (commit.code != 200) return httpErr("读取提交", commit.code)
            val baseTree = JSONObject(commit.body).optJSONObject("tree")?.optString("sha").orEmpty()
            if (baseTree.isEmpty()) return "读取提交树失败"
            val entry = JSONObject().put("path", "$DIR/$id.jsonl").put("mode", "100644").put("type", "blob").put("sha", blobSha)
            val treeBody = JSONObject().put("base_tree", baseTree).put("tree", JSONArray().put(entry))
            val t = Http("POST", "$API/repos/$repo/git/trees", tok).json(treeBody).send()
            if (t.code != 201) return httpErr("上传 $id（tree）", t.code)
            val newTree = JSONObject(t.body).optString("sha")
            val cBody = JSONObject().put("message", "MotoNav: add track $id").put("tree", newTree).put("parents", JSONArray().put(commitSha))
            val nc = Http("POST", "$API/repos/$repo/git/commits", tok).json(cBody).send()
            if (nc.code != 201) return httpErr("上传 $id（commit）", nc.code)
            val newCommit = JSONObject(nc.body).optString("sha")
            val patchBody = JSONObject().put("sha", newCommit).put("force", false)
            val p = Http("PATCH", "$API/repos/$repo/git/refs/heads/${enc(br)}", tok).json(patchBody).send()
            if (p.code == 200) return null
            if (p.code == 422) continue                   // 不是快进（别人刚推过）：整个重试
            return httpErr("上传 $id（更新分支）", p.code)
        }
        return "上传 $id 失败：分支更新冲突，稍后自动重试"
    }

    // ---- HTTP 小工具 ----

    private class Resp(val code: Int, val body: String, val bytes: ByteArray)

    private class Http(private val method: String, private val url: String, private val token: String) {
        private var jsonBody: JSONObject? = null
        private var rawBody = false
        fun json(b: JSONObject): Http { jsonBody = b; return this }
        fun raw(): Http { rawBody = true; return this }
        fun send(): Resp {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", if (rawBody) "application/vnd.github.raw+json" else "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("User-Agent", "MotoNav")
                if (jsonBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
            }
            try {
                if (jsonBody != null) conn.outputStream.use { it.write(jsonBody.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val s: InputStream? = try {
                    if (code in 200..299) conn.inputStream else conn.errorStream
                } catch (_: Exception) { null }
                val bytes = try { s?.use { it.readBytes() } ?: ByteArray(0) } catch (_: Exception) { ByteArray(0) }
                return Resp(code, if (rawBody) "" else String(bytes, Charsets.UTF_8), bytes)
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun httpErr(what: String, code: Int): String = when (code) {
        401 -> "$what：Token 无效或已过期（401）"
        403 -> "$what：没有权限或被 GitHub 限流（403）"
        404 -> "$what：仓库或分支不存在（404）"
        422 -> "$what：请求被拒绝（422）"
        else -> "$what：HTTP $code"
    }
}
