package com.txl.mebot.ui.home

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.txl.mebot.MebotApplication
import com.txl.mebot.data.home.*
import com.txl.mebot.data.local.HomeComposerAttachment
import com.txl.mebot.data.local.HomeDispatchEntity
import com.txl.mebot.ui.schedule.AttachmentFailure
import com.txl.mebot.ui.schedule.clearSchedulePhotoCache
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class HomeComposerState(
    val input: String = "", val revision: Long = 0, val loaded: Boolean = false,
    val items: List<HomeComposerAttachment> = emptyList(), val busy: Boolean = false,
    val importingIndex: Int = 0, val importingTotal: Int = 0,
    val loadFailed: Boolean = false, val saveFailed: Boolean = false,
    val failure: AttachmentFailure? = null, val notice: String? = null,
    val deciding: Boolean = false, val routeError: String? = null,
    val dispatching: Boolean = false, val activeTask: HomeDispatchEntity? = null,
) {
    val editable: Boolean get() = loaded && !loadFailed && !dispatching && activeTask == null
    val mention: HomeBotMention get() = HomeBotMention.parse(input)
    val selectedBot: HomeBot? get() = mention.bot
    private val canAct: Boolean get() = editable && !busy && !deciding && mention.body.isNotBlank()
    val canDecide: Boolean get() = canAct && selectedBot == null
    val canSend: Boolean get() = canAct && selectedBot != null
}

/** 首页拥有自己的输入草稿；选择器不借用日程会话，也不执行 Bot 业务。 */
class HomeComposerViewModel internal constructor(app: Application, private val saved: SavedStateHandle,
    private val repository: HomeComposerRepository, private val router: HomeTextRouter? = null,
    private val dispatcher: HomeDispatchCoordinator? = null) : AndroidViewModel(app) {
    constructor(app: Application, saved: SavedStateHandle) : this(app, saved, (app as MebotApplication).container.homeComposer,
        app.container.homeTextRouter, app.container.homeDispatch)
    private val mutable = MutableStateFlow(HomeComposerState())
    val state = mutable.asStateFlow()
    private val writes = Mutex()
    private var draftSave: Job? = null
    private var observation: Job? = null
    private var storedText = ""
    private var decision: Job? = null
    private var decisionGeneration = 0L
    init { load() }
    private fun load() {
        observation?.cancel()
        cancelDecision()
        observation = viewModelScope.launch {
            try {
                val draft = repository.read()
                storedText = draft.inputText
                // 系统保存的界面快照可能早于最后一次数据库提交；不能把旧快照写回覆盖新草稿。
                val restored = saved.get<String>(INPUT)?.takeIf { saved.get<Long>(REVISION) == draft.revision }
                if (restored == null) { saved.remove<String>(INPUT); saved.remove<Long>(REVISION) }
                val manual = HomeBot.fromId(saved.get<String>(BOT)?.takeIf { saved.get<Long>(BOT_REVISION) == draft.revision })
                val input = restored ?: draft.inputText
                val migratedInput = if (manual != null && !HomeBotMention.parse(input).hasMention)
                    HomeBotMention.parse(input).withBot(manual) else input
                val active = dispatcher?.active()
                mutable.update { it.copy(input = migratedInput, revision = draft.revision,
                    loaded = false, loadFailed = false, deciding = false, routeError = null, activeTask = active) }
                if (migratedInput != input) updateDraft(migratedInput)
                repository.observeAttachments().collect { items ->
                    val first = !mutable.value.loaded
                    mutable.update { it.copy(items = items, loaded = true, loadFailed = false) }
                    if (first && (restored != null || migratedInput != draft.inputText)) savePendingInput()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutable.update { it.copy(loadFailed = true) } }
        }
    }
    fun changeInput(text: String) {
        if (!state.value.editable || text == state.value.input) return
        val before = state.value.mention
        val after = HomeBotMention.parse(text)
        cancelDecision()
        // 沿用的标记只对应旧正文。显式换成另一个标记仍是一次手动选择。
        val input = if (before.bot != null && before.bot == after.bot && before.body != after.body) {
            // 使用现有空标记语法保留正文开头的 @，避免把它解释成已选的 Bot。
            if (after.body.startsWith('@')) "@ ${after.body}" else after.body
        } else text
        updateDraft(input)
        draftSave?.cancel()
        draftSave = viewModelScope.launch { delay(180); writes.withLock { flushInput() } }
    }

    private fun updateDraft(text: String) {
        saved[INPUT] = text
        saved[REVISION] = state.value.revision
        saved.remove<String>(BOT)
        saved.remove<Long>(BOT_REVISION)
        mutable.update { it.copy(input = text, deciding = false, routeError = null) }
    }
    fun savePendingInput(): Job {
        draftSave?.cancel()
        return viewModelScope.launch { writes.withLock { flushInput() } }
    }
    private suspend fun flushInput(): Boolean = withContext(NonCancellable) {
        val before = state.value
        if (!before.loaded || before.loadFailed) return@withContext false
        if (before.input == storedText) {
            saved.remove<String>(INPUT); saved.remove<Long>(REVISION)
            return@withContext true
        }
        // 开始写入后一起提交 revision 和界面状态；取消待执行的草稿保存不能丢掉已提交的版本。
        try {
            val result = repository.saveInput(before.input, before.revision)
            storedText = result.inputText
            mutable.update { it.copy(revision = result.revision, saveFailed = false) }
            if (state.value.input == result.inputText) { saved.remove<String>(INPUT); saved.remove<Long>(REVISION) }
            else saved[REVISION] = result.revision
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { mutable.update { it.copy(saveFailed = true) }; false }
    }
    fun retry() { if (state.value.loadFailed) load() else savePendingInput() }
    fun preparePicker(): Boolean {
        if (!state.value.editable || state.value.busy) return false
        savePendingInput()
        saved[PICKER] = true
        return true
    }
    fun picked(uris: List<Uri>, imagesOnly: Boolean, capture: File? = null) {
        val prepared = saved.remove<Boolean>(PICKER) == true
        if (!prepared || uris.isEmpty() || state.value.busy) {
            capture?.let { viewModelScope.launch(Dispatchers.IO) { it.delete() } }
            return
        }
        mutable.update { it.copy(busy = true, importingTotal = uris.distinct().size, importingIndex = 0, failure = null) }
        viewModelScope.launch {
            try {
                writes.withLock {
                    for ((index, uri) in uris.distinct().withIndex()) {
                        mutable.update { it.copy(importingIndex = index + 1) }
                        try { repository.importUri(uri, imagesOnly) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { report(AttachmentFailure.IMPORT) }
                    }
                }
                clearSchedulePhotoCache()
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { capture?.delete() }
                mutable.update { it.copy(busy = false, importingIndex = 0, importingTotal = 0) }
            }
        }
    }
    fun pickLocal(uri: Uri) {
        val selected = state.value.items.firstOrNull { it.link.sourceUri == uri.toString() }
        if (selected != null) remove(selected.asset.id)
        else if (preparePicker()) picked(listOf(uri), true)
    }
    fun remove(id: String) {
        if (!state.value.editable || state.value.busy) return
        mutable.update { it.copy(busy = true, failure = null) }
        viewModelScope.launch {
            try {
                writes.withLock { repository.remove(id) }
                clearSchedulePhotoCache()
                runCatching { repository.cleanPendingDeletions() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { report(AttachmentFailure.REMOVE) }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }
    suspend fun prepareCamera(): Uri? {
        if (!preparePicker()) return null
        val app = getApplication<Application>()
        val file = withContext(Dispatchers.IO) {
            val directory = File(app.filesDir, "media/originals/home-capture-staging").apply { mkdirs() }
            directory.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86_400_000 }?.forEach { it.delete() }
            File(directory, "${UUID.randomUUID()}.jpg").apply { createNewFile() }
        }
        saved[CAMERA] = file.name
        return FileProvider.getUriForFile(app, "${app.packageName}.attachments", file)
    }
    fun cameraResult(success: Boolean) {
        val name = saved.remove<String>(CAMERA)
        if (name == null || !Regex("[a-f0-9-]+\\.jpg").matches(name)) { picked(emptyList(), true); return }
        val app = getApplication<Application>()
        val file = File(app.filesDir, "media/originals/home-capture-staging/$name")
        if (success) picked(listOf(FileProvider.getUriForFile(app, "${app.packageName}.attachments", file)), true, file)
        else picked(emptyList(), true, file)
    }
    suspend fun fileIntent(item: HomeComposerAttachment): Intent? {
        val file = repository.fileFor(item.asset.id) ?: run { report(AttachmentFailure.MISSING); return null }
        val app = getApplication<Application>()
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.attachments", file, item.link.displayName)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.asset.mimeType).apply {
            clipData = ClipData.newRawUri("attachment", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    fun report(failure: AttachmentFailure) { mutable.update { it.copy(failure = failure) } }
    fun chooseBot(bot: HomeBot) {
        if (!state.value.editable) return
        cancelDecision()
        updateDraft(state.value.mention.withBot(bot))
        savePendingInput()
    }

    private fun cancelDecision() {
        decisionGeneration++
        decision?.cancel()
        decision = null
    }

    fun decide() {
        val before = state.value
        val client = router ?: return
        if (!before.canDecide) return
        val generation = ++decisionGeneration
        val text = before.mention.body
        mutable.update { it.copy(deciding = true, routeError = null) }
        decision = viewModelScope.launch {
            try {
                val bot = client.choose(text)
                val current = state.value
                if (decisionGeneration == generation && current.editable && current.mention.body == text) {
                    updateDraft(current.mention.withBot(bot))
                    savePendingInput()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (decisionGeneration == generation) mutable.update {
                    it.copy(routeError = (error as? HomeRouteFailure)?.userMessage ?: "暂时无法判断，可手动输入 @Bot")
                }
            } finally {
                if (decisionGeneration == generation) mutable.update { it.copy(deciding = false) }
            }
        }
    }
    fun send() {
        val before = state.value
        val bot = before.selectedBot ?: return
        if (!before.canSend || dispatcher == null) return
        cancelDecision()
        draftSave?.cancel()
        mutable.update { it.copy(dispatching = true, failure = null, routeError = null) }
        viewModelScope.launch { writes.withLock {
            try {
                if (!flushInput()) return@withLock
                val current = state.value
                val ticket = dispatcher.dispatch(bot, HomeSendSnapshot(current.input, current.revision, current.items))
                val draft = repository.read()
                storedText = draft.inputText
                saved.remove<String>(INPUT); saved.remove<Long>(REVISION); saved.remove<String>(BOT); saved.remove<Long>(BOT_REVISION)
                mutable.update { it.copy(input = draft.inputText, revision = draft.revision, items = emptyList(),
                    deciding = false,
                    activeTask = ticket.takeUnless { record -> record.dismissed }, notice = if (bot == HomeBot.FLASHNOTE) "已保存闪念" else null) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { mutable.update { it.copy(routeError = error.message?.takeIf { msg -> msg.length < 130 } ?: "发送未成功，文字和附件已保留，请重试") } }
            finally { mutable.update { it.copy(dispatching = false) } }
        } }
    }
    fun closeTask() {
        val ticket = state.value.activeTask ?: return
        viewModelScope.launch {
            try { dispatcher?.dismiss(ticket.id); mutable.update { if (it.activeTask?.id == ticket.id) it.copy(activeTask = null) else it } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutable.update { it.copy(notice = "会话暂未关闭，请重试") } }
        }
    }
    fun dismissNotice() { mutable.update { it.copy(notice = null) } }
    companion object {
        private const val INPUT = "home_composer_input"
        private const val REVISION = "home_composer_input_revision"
        private const val PICKER = "home_composer_picker"
        private const val CAMERA = "home_composer_camera"
        private const val BOT = "home_composer_bot"
        private const val BOT_REVISION = "home_composer_bot_revision"
    }
}
