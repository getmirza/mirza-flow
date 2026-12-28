package app.getmirza.qalam

import android.app.Activity
import app.getmirza.library.LibraryApi
import app.getmirza.library.MoveResult
import java.util.concurrent.Executor

/**
 * Rename and delete for a link, a document and a file that is only in the account; a recording has [RecordingActions].
 * The file's page («⋯») and the menu of a held row in the library both use these, so they ask and say the same.
 */
object FileActions {
    fun askRename(activity: Activity, io: Executor, source: SourceItem, onDone: () -> Unit) {
        MirzaDialog.askText(activity, tr("تغییر نام", "Rename"), source.title, tr("ذخیره", "Save")) { name ->
            io.execute { Sources.get(activity).rename(source.id, name); done(activity, onDone) }
        }
    }

    /** The name is kept in the account, so the bot, the site and other phones show it too. */
    fun askRename(activity: Activity, io: Executor, api: MirzaApi, row: SyncRow, onDone: () -> Unit) {
        val ref = row.clientRef ?: return
        MirzaDialog.askText(activity, tr("تغییر نام", "Rename"), AppLibraryHost.shownTitle(activity, row), tr("ذخیره", "Save")) { typed ->
            val name = typed.trim().take(Payload.MAX_TITLE).ifBlank { return@askText }
            io.execute {
                val ok = LibraryApi(api).rename(ref, name) == MoveResult.Done
                if (ok) LibraryDb.get(activity).setServerTitle(row.uid, name)
                Monitoring.event("remote_rename", mapOf("ok" to ok))
                activity.runOnUiThread {
                    if (activity.isDestroyed) return@runOnUiThread
                    if (ok) onDone() else Snack.show(activity, tr("نام عوض نشد؛ اتصال را بررسی کنید.", "The name wasn't changed; check the connection."), long = true)
                }
            }
        }
    }

    fun confirmDelete(activity: Activity, io: Executor, source: SourceItem, onDeleted: () -> Unit) {
        val what = if (source.pdfUri != null) tr("با PDF، عکس صفحه‌ها، متن و خروجی‌هایش", "with its PDF, page photos, text and outputs") else tr("با متن و خروجی‌هایش", "with its text and outputs")
        MirzaDialog.show(activity, tr("حذف؟", "Delete?"), tr("«${source.title}» $what از گوشی پاک می‌شود.", "“${source.title}” $what will be removed from the phone."), listOf(
            DialogButton(tr("لغو", "Cancel")),
            DialogButton(tr("حذف", "Delete"), DialogButton.Style.DANGER) {
                io.execute { runCatching { Sources.get(activity).delete(source.id) }; done(activity, onDeleted) }
            },
        ))
    }

    private fun done(activity: Activity, then: () -> Unit) = activity.runOnUiThread { if (!activity.isDestroyed) then() }
}
