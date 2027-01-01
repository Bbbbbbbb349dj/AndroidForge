package com.nuvio.app.features.downloads

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.appcompat.app.AppCompatActivity
import com.nuvio.app.core.deeplink.AppDeepLinkRepository
import com.nuvio.app.core.deeplink.LocalSidecarSubtitleItem
import com.nuvio.app.core.ui.NuvioToastController
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal actual object LocalFolderVideosPlatform {
    private const val PREFS_NAME = "nuvio_local_video_folders"
    private const val META_CACHE_PREFS = "nuvio_local_media_meta_v1"
    private const val KEY_TREE_URIS = "folder_tree_uris"
    private const val REQUEST_ADD_LOCAL_FOLDER = 51044
    private const val REQUEST_PICK_SINGLE_VIDEO = 51045
    private const val MAX_SCAN_DEPTH = 5
    private const val MAX_FILES_PER_SCAN = 1500

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "avi", "webm", "mov", "m4v", "ts", "m2ts",
        "mts", "flv", "wmv", "3gp", "3g2", "mpg", "mpeg", "ogv", "vob", "m3u8",
    )
    private val SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "ass", "ssa", "sub", "ttml")
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

    private val httpClient by lazy {
        OkHttpClient.Builder().eventListenerFactory(com.nuvio.app.core.diagnostics.DiagnosticNetworkListener.factory("local-metadata"))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scanJob: Job? = null
    private var appContext: Context? = null
    private var activityRef: WeakReference<AppCompatActivity>? = null

    private val _state = MutableStateFlow(LocalFolderVideosState(isSupported = true))
    actual val state: StateFlow<LocalFolderVideosState> = _state.asStateFlow()

    fun initialize(context: Context) {
        val app = context.applicationContext
        val firstInit = appContext == null
        appContext = app
        if (firstInit) {
            refresh()
        }
    }

    fun bindActivity(activity: AppCompatActivity) {
        activityRef = WeakReference(activity)
        if (appContext == null) {
            initialize(activity.applicationContext)
        }
    }

    fun unbindActivity(activity: AppCompatActivity) {
        if (activityRef?.get() === activity) {
            activityRef = null
        }
    }

    private var registering=false
    private var pendingTree:String?=null
    fun registerPortable(){ pickTree(true) }
    actual fun addFolder()=pickTree(false)
    private fun pickTree(portable:Boolean) {
        registering=portable
        val activity = activityRef?.get()
        if (activity == null) {
            NuvioToastController.show("Unable to open folder picker right now")
            return
        }
        runCatching {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
                )
            }
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQUEST_ADD_LOCAL_FOLDER)
        }.onFailure { err ->
            NuvioToastController.show(err.message ?: "Android folder picker is unavailable on this device")
        }
    }

    actual fun pickAndPlaySingleVideo() {
        val activity = activityRef?.get()
        if (activity == null) {
            NuvioToastController.show("Unable to open file picker right now")
            return
        }
        runCatching {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "video/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf(
                        "video/*",
                        "application/mp4",
                        "application/x-matroska",
                        "application/vnd.apple.mpegurl",
                        "application/x-mpegurl",
                    ),
                )
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
                )
            }
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQUEST_PICK_SINGLE_VIDEO)
        }.onFailure { err ->
            NuvioToastController.show(err.message ?: "Unable to open video file picker")
        }
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_ADD_LOCAL_FOLDER && requestCode != REQUEST_PICK_SINGLE_VIDEO) {
            return false
        }
        if (resultCode != Activity.RESULT_OK) return true
        val uri = data?.data ?: return true
        val ctx = appContext ?: activityRef?.get()?.applicationContext ?: return true

        when (requestCode) {
            REQUEST_ADD_LOCAL_FOLDER -> {
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or (data.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION),
                    )
                }
                if(registering) pendingTree=uri.toString()
                registering=false
                val saved = getSavedTreeUris(ctx).toMutableSet()
                saved.add(uri.toString())
                saveTreeUris(ctx, saved)
                NuvioToastController.show("Added folder: ${friendlyTreeName(uri)}")
                refresh()
            }

            REQUEST_PICK_SINGLE_VIDEO -> {
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                val name = resolveDisplayName(ctx, uri)
                val mime = runCatching { ctx.contentResolver.getType(uri) }.getOrNull()
                val parsed = LocalMediaParser.parse(name)
                AppDeepLinkRepository.openLocalVideo(
                    uri = uri.toString(),
                    title = parsed.cleanTitle,
                    filename = name,
                    subtitle = "Local Storage",
                    mimeType = mime,
                    seasonNumber = parsed.seasonNumber,
                    episodeNumber = parsed.episodeNumber,
                    episodeTitle = parsed.episodeTitle,
                    contentType = if (parsed.isSeries) "series" else "movie",
                    parentMetaType = if (parsed.isSeries) "series" else "movie",
                )
            }
        }
        return true
    }

    actual fun removeFolder(treeUri: String) {
        val ctx = appContext ?: return
        val saved = getSavedTreeUris(ctx).toMutableSet()
        if (saved.remove(treeUri)) {
            saveTreeUris(ctx, saved)
            runCatching {
                ctx.contentResolver.releasePersistableUriPermission(
                    Uri.parse(treeUri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            refresh()
        }
    }

    private var restoration:kotlinx.coroutines.Job?=null
    fun stopRestore(){ restoration?.cancel() }
    fun restore(tree:String,migrate:Boolean,report:(String)->Unit) {
        val ctx=appContext ?: return
        if(restoration?.isActive==true) return
        val files=state.value.videos.filter { it.folderUri==tree }
        val profile=com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        report("Restoring…")
        restoration=scope.launch {
            try {
                val count=recoverFolder(ctx,tree,files,profile,migrate)
                report("Added $count of ${files.size}. Other videos already indexed, unavailable or unidentified.")
            } catch(e:CancellationException){report("Recovery stopped");throw e}
            catch(_:Exception){report("Recovery failed. Check folder access.")}
        }
    }

    actual fun refresh() {
        val ctx = appContext ?: return
        scanJob?.cancel()
        val startingProfile=com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        scanJob = scope.launch {
            val savedUris = getSavedTreeUris(ctx)
            val folderItems = savedUris.map { raw ->
                LocalVideoFolder(
                    treeUri = raw,
                    displayName = friendlyTreeName(Uri.parse(raw)),
                )
            }
            _state.value = _state.value.copy(
                isSupported = true,
                isScanning = savedUris.isNotEmpty(),
                folders = folderItems,
                errorMessage = null,
            )
            if (savedUris.isEmpty()) {
                _state.value = LocalFolderVideosState(
                    isSupported = true,
                    isScanning = false,
                    folders = emptyList(),
                    videos = emptyList(),
                )
                return@launch
            }

            val discovered = mutableListOf<LocalVideoFileItem>()
            val seenUris = HashSet<String>()
            for (folder in folderItems) {
                if (discovered.size >= MAX_FILES_PER_SCAN) break
                runCatching {
                    val treeUri = Uri.parse(folder.treeUri)
                    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                    scanDocumentFolder(
                        ctx = ctx,
                        treeUri = treeUri,
                        parentDocId = rootDocId,
                        rootFolderUri = folder.treeUri,
                        folderLabel = folder.displayName,
                        parentFolderLabel = null,
                        depth = 0,
                        seenUris = seenUris,
                        out = discovered,
                    )
                }
            }

            // Publish immediately so local files appear right away, then enrich posters/metadata
            _state.value = LocalFolderVideosState(
                isSupported = true,
                isScanning = discovered.isNotEmpty(),
                folders = folderItems,
                videos = discovered,
            )

            if (discovered.isNotEmpty()) {
                val pending=pendingTree
                if(pending!=null && startingProfile==com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) {
                    try {
                        recoverFolder(ctx,pending,discovered.filter {it.folderUri==pending},startingProfile,false)
                    } catch(e:CancellationException){throw e} catch(_:Exception){
                        com.nuvio.app.core.diagnostics.Observability.event("portable","restore-failed")
                    }
                }
                val enriched = try {
                    enrichWithCinemetaPosters(ctx, discovered)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    discovered
                }
                currentCoroutineContext().ensureActive()
                _state.value = LocalFolderVideosState(
                    isSupported = true,
                    isScanning = false,
                    folders = folderItems,
                    videos = enriched,
                )
                if(pending!=null && startingProfile==com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) {
                    val known=DownloadsRepository.uiState.value.items.mapNotNull {it.localFileUri}.toSet()
                    try {
                        recoverFolder(ctx,pending,enriched.filter {it.folderUri==pending && it.uri !in known && it.resolvedMetaId!=null},startingProfile,false)
                        pendingTree=null
                    } catch(e:CancellationException){throw e} catch(_:Exception){
                        com.nuvio.app.core.diagnostics.Observability.event("portable","legacy-restore-failed")
                    }
                }
            }
        }
    }

    private data class FolderEntryRow(
        val docId: String,
        val name: String,
        val mime: String,
        val sizeBytes: Long,
        val lastMod: Long,
    )

    private fun scanDocumentFolder(
        ctx: Context,
        treeUri: Uri,
        parentDocId: String,
        rootFolderUri: String,
        folderLabel: String,
        parentFolderLabel: String?,
        depth: Int,
        seenUris: MutableSet<String>,
        out: MutableList<LocalVideoFileItem>,
    ) {
        if (depth > MAX_SCAN_DEPTH || out.size >= MAX_FILES_PER_SCAN) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )

        val subDirs = mutableListOf<Pair<String, String>>()
        val rows = mutableListOf<FolderEntryRow>()

        runCatching {
            ctx.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val docId = if (idIdx >= 0) cursor.getString(idIdx) else null
                    if (docId.isNullOrBlank()) continue
                    val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)?.trim().orEmpty()
                    if (name.isEmpty() || name.startsWith(".")) continue
                    val mime = (if (mimeIdx >= 0) cursor.getString(mimeIdx) else null)?.trim().orEmpty()

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if(name!="Nuvio Assets") subDirs += docId to name
                    } else {
                        val sizeBytes = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                        val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                        rows += FolderEntryRow(docId, name, mime, sizeBytes, lastMod)
                    }
                }
            }
        }

        // Detect local folder artwork (poster.jpg, folder.jpg, cover.png, backdrop.jpg, etc.)
        var folderPosterUri: String? = null
        var folderBackdropUri: String? = null
        val subtitleFiles = mutableListOf<Pair<String, String>>() // (name, uri)

        for (row in rows) {
            val ext = row.name.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext in IMAGE_EXTENSIONS) {
                val stem = row.name.substringBeforeLast('.').lowercase(Locale.US)
                val imgUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, row.docId).toString()
                if (stem in setOf("poster", "folder", "cover", "thumb")) {
                    folderPosterUri = imgUri
                } else if (stem in setOf("backdrop", "fanart", "background", "banner")) {
                    folderBackdropUri = imgUri
                }
            } else if (ext in SUBTITLE_EXTENSIONS) {
                val subUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, row.docId).toString()
                subtitleFiles += row.name to subUri
            }
        }

        for (row in rows) {
            if (out.size >= MAX_FILES_PER_SCAN) break
            val ext = row.name.substringAfterLast('.', "").lowercase(Locale.US)
            val isVideo = row.mime.startsWith("video/", ignoreCase = true) ||
                row.mime.equals("application/x-matroska", ignoreCase = true) ||
                row.mime.equals("application/mp4", ignoreCase = true) ||
                ext in VIDEO_EXTENSIONS
            if (!isVideo) continue

            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, row.docId)
            val uriStr = fileUri.toString()
            if (!seenUris.add(uriStr)) continue

            val videoStem = row.name.substringBeforeLast('.', row.name)
            val sidecars = subtitleFiles.mapNotNull { (subName, subUri) ->
                val subNoExt = subName.substringBeforeLast('.')
                val matched=listOf(videoStem,stripNuvioDownloadSuffix(videoStem)).firstOrNull {
                    subNoExt.equals(it,true) || subNoExt.startsWith("$it.",true)
                }
                if (matched!=null) {
                    val langSuffix = subNoExt.drop(matched.length).trim('.').ifBlank { "External" }
                    LocalSidecarSubtitleItem(
                        uri = subUri,
                        language = langSuffix.take(8).lowercase(Locale.US),
                        label = langSuffix,
                    )
                } else {
                    null
                }
            }

            // Also check same-stem image e.g. MovieName.jpg
            val stemPosterUri = rows.firstOrNull { r ->
                val rExt = r.name.substringAfterLast('.', "").lowercase(Locale.US)
                rExt in IMAGE_EXTENSIONS && r.name.substringBeforeLast('.').equals(videoStem, ignoreCase = true)
            }?.let { r -> DocumentsContract.buildDocumentUriUsingTree(treeUri, r.docId).toString() }

            val parsed = LocalMediaParser.parse(
                filename = row.name,
                parentFolderName = folderLabel,
                grandParentFolderName = parentFolderLabel,
            )

            com.nuvio.app.core.diagnostics.Observability.event("local-metadata", "filename-parsed", "DEBUG", mapOf(
                "filenameLength" to row.name.length.toLong(), "titleLength" to parsed.cleanTitle.length.toLong(),
                "series" to if (parsed.isSeries) 1L else 0L, "yearDetected" to if (parsed.year != null) 1L else 0L,
                "episodeDetected" to if (parsed.episodeNumber != null) 1L else 0L, "localPoster" to if (stemPosterUri != null) 1L else 0L))
            out += LocalVideoFileItem(
                id = uriStr,
                uri = uriStr,
                title = parsed.cleanTitle,
                filename = row.name,
                folderUri = rootFolderUri,
                folderName = folderLabel,
                sizeBytes = row.sizeBytes.coerceAtLeast(0L),
                lastModifiedMs = row.lastMod.coerceAtLeast(0L),
                mimeType = row.mime.ifEmpty { null },
                extensionLabel = ext.uppercase(Locale.US).ifBlank { "VIDEO" },
                year = parsed.year,
                isSeries = parsed.isSeries,
                seriesKey = if (parsed.isSeries) LocalMediaParser.canonicalSeriesKey(parsed.cleanTitle) else null,
                seasonNumber = parsed.seasonNumber,
                episodeNumber = parsed.episodeNumber,
                episodeTitle = parsed.episodeTitle,
                posterUrl = stemPosterUri,
                backgroundUrl = null,
                episodeThumbnailUrl = stemPosterUri,
                sidecarSubtitles = sidecars,
            )
        }

        for ((subDocId, subLabel) in subDirs) {
            if (out.size >= MAX_FILES_PER_SCAN) break
            scanDocumentFolder(
                ctx = ctx,
                treeUri = treeUri,
                parentDocId = subDocId,
                rootFolderUri = rootFolderUri,
                folderLabel = subLabel,
                parentFolderLabel = folderLabel,
                depth = depth + 1,
                seenUris = seenUris,
                out = out,
            )
        }
    }

    private data class CachedCinemetaEntry(
        val imdbId: String,
        val name: String,
        val year: Int?,
        val poster: String?,
        val background: String?,
        val episodes: Map<String, Pair<String?, String?>> = emptyMap(), // "s:e" -> (title, thumb)
    )

    private suspend fun enrichWithCinemetaPosters(
        ctx: Context,
        items: List<LocalVideoFileItem>,
    ): List<LocalVideoFileItem> = coroutineScope {
        val prefs = ctx.getSharedPreferences(META_CACHE_PREFS, Context.MODE_PRIVATE)
        val gate = Semaphore(4)

        val managed = DownloadsRepository.uiState.value.items
        val managedByUri = managed.filter { !it.localFileUri.isNullOrBlank() }.groupBy { it.localFileUri }
        val managedByName = managed.groupBy { it.fileName }
        fun managedMatch(item: LocalVideoFileItem): DownloadItem? =
            managedByUri[item.uri]?.singleOrNull() ?: managedByName[item.filename]?.singleOrNull()?.takeIf {
                val stem = item.filename.substringBeforeLast('.')
                stripNuvioDownloadSuffix(stem) != stem
            }
        // Matching cache is independent of the playback/group key. Preserve Unicode
        // titles to avoid caching unrelated non-Latin films under the same identity.
        fun identity(item: LocalVideoFileItem) = normalizedLocalTitle(item.title) + "::" + (item.year ?: 0)
        val uniqueQueries = items.filter { managedMatch(it) == null }.map { item ->
            Triple(
                if (item.isSeries) "series" else "movie",
                identity(item),
                item.title to item.year,
            )
        }.distinctBy { "${it.first}::${it.second}" }

        val resolvedMap = mutableMapOf<String, CachedCinemetaEntry?>()
        for (chunk in uniqueQueries.chunked(16)) {
            currentCoroutineContext().ensureActive()
            resolvedMap.putAll(chunk.map { (mediaType, keySlug, titleAndYear) ->
                async {
                    val mapKey = "$mediaType::$keySlug"
                    val meta = gate.withPermit {
                        lookupCinemeta(prefs, mediaType, keySlug, titleAndYear.first, titleAndYear.second)
                    }
                    mapKey to meta
                }
            }.awaitAll())
        }

        items.map { item ->
            val mediaType = if (item.isSeries) "series" else "movie"
            managedMatch(item)?.let { original ->
                com.nuvio.app.core.diagnostics.Observability.event("local-metadata", "managed-download-match", "DEBUG")
                val oldRecord = OfflineMetadataRepository[original.parentMetaId]
                val record = oldRecord?.takeIf { it.showId == original.parentMetaId && it.type.equals(original.parentMetaType,true) && normalizedLocalTitle(it.title)==normalizedLocalTitle(original.title) }
                val video = record?.videos?.singleOrNull { it.season == original.seasonNumber && it.episode == original.episodeNumber }
                return@map item.copy(title=original.title, resolvedMetaId=original.parentMetaId,
                    isSeries=original.isEpisode, seasonNumber=original.seasonNumber,episodeNumber=original.episodeNumber,
                    seriesKey=if(original.isEpisode)original.parentMetaId else null,
                    episodeTitle=original.episodeTitle,posterUrl=record?.poster ?: original.poster.takeIf { oldRecord == null },
                    backgroundUrl=record?.background ?: original.background.takeIf { oldRecord == null },
                    episodeThumbnailUrl=video?.thumbnail ?: record?.background ?: record?.poster)
            }
            val keySlug = identity(item)
            val meta = resolvedMap["$mediaType::$keySlug"] ?: run {
                com.nuvio.app.core.diagnostics.Observability.event("local-metadata", "no-confident-match", "DEBUG")
                return@map item
            }
            com.nuvio.app.core.diagnostics.Observability.event("local-metadata", "metadata-match", "DEBUG", mapOf(
                "posterAvailable" to if (meta.poster != null) 1L else 0L, "episodeEntries" to meta.episodes.size.toLong()))
            val epInfo = if (item.isSeries && item.seasonNumber != null && item.episodeNumber != null) {
                meta.episodes["${item.seasonNumber}:${item.episodeNumber}"]
            } else {
                null
            }
            item.copy(
                title = meta.name.ifBlank { item.title },
                year = item.year ?: meta.year,
                posterUrl = item.posterUrl ?: meta.poster,
                backgroundUrl = item.backgroundUrl ?: meta.background,
                episodeTitle = epInfo?.first ?: item.episodeTitle,
                episodeThumbnailUrl = epInfo?.second ?: item.episodeThumbnailUrl ?: meta.background,
                resolvedMetaId = meta.imdbId.takeIf { it.isNotBlank() },
            )
        }
    }

    private fun lookupCinemeta(
        prefs: android.content.SharedPreferences,
        mediaType: String,
        keySlug: String,
        queryTitle: String,
        queryYear: Int?,
    ): CachedCinemetaEntry? {
        if (queryTitle.length < 2) return null
        val cacheKey = "v372safe3::$mediaType::$keySlug::${queryYear ?: 0}"
        val cachedJson = prefs.getString(cacheKey, null)
        if (cachedJson != null && cachedJson != "NONE") {
            runCatching { parseCachedEntry(JSONObject(cachedJson)) }.getOrNull()?.let {
                com.nuvio.app.core.diagnostics.Observability.event("local-metadata", "poster-cache-hit", "DEBUG")
                return it
            }
        }
        // Cache only completed, confidently negative searches for a short period.
        // Network failures remain retryable; a manual correction still overrides artwork.
        val missedAt = prefs.getLong("$cacheKey.miss", 0L)
        if (System.currentTimeMillis() - missedAt in 0L until 15 * 60 * 1000L) return null
        fun noConfidentMatch(): CachedCinemetaEntry? {
            com.nuvio.app.core.diagnostics.Observability.event("local-metadata", "poster-match-rejected", "DEBUG")
            prefs.edit().putLong("$cacheKey.miss", System.currentTimeMillis()).apply()
            return null
        }

        return runCatching {
            fun search(title: String): List<JSONObject> {
                val encoded = URLEncoder.encode(title, "UTF-8").replace("+", "%20")
                val body = httpGetString("https://v3-cinemeta.strem.io/catalog/$mediaType/top/search=$encoded.json")
                    ?: error("Cinemeta search unavailable")
                val metas = JSONObject(body).optJSONArray("metas") ?: error("Cinemeta search missing metas")
                return (0 until metas.length()).mapNotNull { metas.optJSONObject(it) }
            }
            fun candidates(objects: List<JSONObject>) = objects.map { obj ->
                LocalMatchCandidate(obj.optString("id"), obj.optString("name"),
                    Regex("""\b(19\d{2}|20\d{2})\b""").find(obj.optString("releaseInfo"))?.value?.toIntOrNull(),
                    obj.optString("type", mediaType))
            }
            var objects = search(queryTitle)
            val initial = candidates(objects)
            val match = chooseLocalMatch(queryTitle, queryYear, mediaType, initial) ?: run {
                // Preserve a legitimate numeric title. Only try a release-year interpretation if the full name is absent.
                val normalizedQuery = normalizedLocalTitle(queryTitle)
                if (queryYear != null || initial.any { normalizedLocalTitle(it.name) == normalizedQuery }) return@runCatching noConfidentMatch()
                val hint = Regex("""^(.+?)\s+(19\d{2}|20\d{2})$""").matchEntire(queryTitle) ?: return@runCatching noConfidentMatch()
                objects = (objects + search(hint.groupValues[1])).distinctBy { it.optString("id") }
                chooseLocalMatch(hint.groupValues[1], hint.groupValues[2].toInt(), mediaType, candidates(objects))
            } ?: return@runCatching noConfidentMatch()
            val chosen = objects.firstOrNull { it.optString("id") == match.id } ?: return@runCatching null

            val imdbId = chosen.optString("id").trim()
            val officialName = chosen.optString("name").trim().ifBlank { queryTitle }
            val poster = chosen.optString("poster").trim().takeIf { it.startsWith("http") }
                ?: imdbId.takeIf { it.startsWith("tt") }?.let { "https://images.metahub.space/poster/medium/$it/img" }
            val background = chosen.optString("background").trim().takeIf { it.startsWith("http") }
                ?: imdbId.takeIf { it.startsWith("tt") }?.let { "https://images.metahub.space/background/medium/$it/img" }
            val releaseYear = Regex("""\b(19\d{2}|20\d{2})\b""")
                .find(chosen.optString("releaseInfo"))?.value?.toIntOrNull()

            val episodeMap = HashMap<String, Pair<String?, String?>>()
            if (mediaType == "series" && imdbId.startsWith("tt")) {
                runCatching {
                    val detailBody = httpGetString("https://v3-cinemeta.strem.io/meta/series/$imdbId.json")
                    val videos = detailBody?.let { JSONObject(it).optJSONObject("meta")?.optJSONArray("videos") }
                    if (videos != null) {
                        for (j in 0 until videos.length()) {
                            val v = videos.optJSONObject(j) ?: continue
                            val s = v.optInt("season", -1)
                            val e = v.optInt("episode", v.optInt("number", -1))
                            if (s >= 0 && e >= 0) {
                                val epName = v.optString("name").ifBlank { v.optString("title") }.trim().ifBlank { null }
                                val epThumb = v.optString("thumbnail").trim().takeIf { it.startsWith("http") }
                                episodeMap["$s:$e"] = epName to epThumb
                            }
                        }
                    }
                }
            }

            val entry = CachedCinemetaEntry(
                imdbId = imdbId,
                name = officialName,
                year = releaseYear,
                poster = poster,
                background = background,
                episodes = episodeMap,
            )
            prefs.edit().remove("$cacheKey.miss").putString(cacheKey, serializeCachedEntry(entry).toString()).apply()
            entry
        }.getOrNull()
    }

    private fun serializeCachedEntry(entry: CachedCinemetaEntry): JSONObject {
        val obj = JSONObject()
        obj.put("imdbId", entry.imdbId)
        obj.put("name", entry.name)
        entry.year?.let { obj.put("year", it) }
        entry.poster?.let { obj.put("poster", it) }
        entry.background?.let { obj.put("background", it) }
        val epsObj = JSONObject()
        entry.episodes.forEach { (k, pair) ->
            val eo = JSONObject()
            pair.first?.let { eo.put("t", it) }
            pair.second?.let { eo.put("u", it) }
            epsObj.put(k, eo)
        }
        obj.put("eps", epsObj)
        return obj
    }

    private fun parseCachedEntry(obj: JSONObject): CachedCinemetaEntry {
        val eps = HashMap<String, Pair<String?, String?>>()
        val epsObj = obj.optJSONObject("eps")
        if (epsObj != null) {
            val keys = epsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val eo = epsObj.optJSONObject(k) ?: continue
                eps[k] = eo.optString("t").ifBlank { null } to eo.optString("u").ifBlank { null }
            }
        }
        return CachedCinemetaEntry(
            imdbId = obj.optString("imdbId"),
            name = obj.optString("name"),
            year = if (obj.has("year")) obj.optInt("year") else null,
            poster = obj.optString("poster").ifBlank { null },
            background = obj.optString("background").ifBlank { null },
            episodes = eps,
        )
    }

    private fun httpGetString(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "NuvioEnhanced/1.21")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.string()
        }
    }

    internal fun resolveDisplayName(ctx: Context, uri: Uri): String {
        if (uri.scheme.equals("content", ignoreCase = true)) {
            runCatching {
                ctx.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)?.trim()
                            if (!name.isNullOrEmpty()) return name
                        }
                    }
                }
            }
        }
        return uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "Local Video"
    }

    internal fun cleanVideoTitle(filename: String): String =
        LocalMediaParser.parse(filename).cleanTitle

    private fun friendlyTreeName(uri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: uri.lastPathSegment
            ?: return "Local Folder"
        val cleaned = docId.substringAfter(':', docId).trim('/')
        return if (cleaned.isEmpty()) "Internal Storage" else cleaned.substringAfterLast('/')
    }

    private fun getSavedTreeUris(ctx: Context): List<String> {
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_TREE_URIS, emptySet())
            .orEmpty()
        return raw.filter { it.isNotBlank() }.sorted()
    }

    private fun saveTreeUris(ctx: Context, uris: Set<String>) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_TREE_URIS, uris)
            .apply()
    }
}
