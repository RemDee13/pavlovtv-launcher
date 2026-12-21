package io.github.remdee13.pavlovtv.net

import io.github.remdee13.pavlovtv.data.SettingsBackup
import io.github.remdee13.pavlovtv.net.LanServer.Companion.esc
import io.github.remdee13.pavlovtv.net.LanServer.Companion.js
import io.github.remdee13.pavlovtv.net.LanServer.Response
import kotlinx.coroutines.CoroutineScope

/** Texts for the phone page, already in the user's language. */
data class BackupPageText(
    val title: String,
    val saveHint: String,
    val save: String,
    val restoreHint: String,
    val restore: String,
    val confirm: String,
    val restoring: String,
    val done: String,
    val bad: String,
)

/**
 * "Settings on your phone": the phone downloads the TV's settings as a file, or sends a saved one
 * back. [export] makes the file; [restore] applies one and says whether it was a PavlovTV backup.
 */
class BackupServer(
    private val text: BackupPageText,
    private val export: () -> String,
    private val restore: suspend (String) -> Boolean,
) {
    private val server = LanServer(SettingsBackup.MAX_SIZE) { request ->
        when {
            request.method == "GET" && request.path == "" -> Response.html(page())
            request.method == "GET" && request.path == SettingsBackup.FILE_NAME ->
                Response(200, "application/json; charset=utf-8", export().toByteArray(), fileName = SettingsBackup.FILE_NAME)
            request.method == "POST" && request.path == "restore" -> {
                val ok = restore(request.body.toString(Charsets.UTF_8))
                Response.json("""{"ok":$ok}""")
            }
            else -> Response.text(404, "not found")
        }
    }

    /** Starts listening and returns the address to show as a QR code, or null without a network. */
    fun start(scope: CoroutineScope): String? = server.start(scope)

    fun stop() = server.stop()

    private fun page(): String = """
<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(text.title)}</title>
<style>${LanServer.PAGE_STYLE}
a.b{box-sizing:border-box;display:block;margin-top:16px;padding:16px;border-radius:999px;text-align:center;text-decoration:none;font:600 16px system-ui,-apple-system,sans-serif;background:rgba(255,255,255,.9);color:#1b1b3a}
hr{border:0;border-top:1px solid rgba(255,255,255,.25);margin:24px 0 8px}</style></head><body><div class="card">
<h1>${esc(text.title)}</h1>
<p>${esc(text.saveHint)}</p>
<a class="b" id="d" download="${SettingsBackup.FILE_NAME}">${esc(text.save)}</a>
<hr><p>${esc(text.restoreHint)}</p>
<label>${esc(text.restore)}<input id="i" type="file" accept=".json,application/json,text/plain" hidden></label>
<div id="s"></div></div>
<script>
const d=document.getElementById('d'),i=document.getElementById('i'),s=document.getElementById('s'),b=location.pathname.replace(/\/+$/,'');
d.href=b+'/${SettingsBackup.FILE_NAME}';
i.onchange=async()=>{const f=i.files[0];i.value='';if(!f)return;
if(f.size>${SettingsBackup.MAX_SIZE}){s.textContent='${js(text.bad)}';return}
if(!confirm('${js(text.confirm)}'))return;s.textContent='${js(text.restoring)}';
try{const r=await fetch(b+'/restore',{method:'POST',body:await f.text()});const j=await r.json();
s.textContent=j.ok?'${js(text.done)}':'${js(text.bad)}'}catch(e){s.textContent='${js(text.bad)}'}};
</script></body></html>
""".trimIndent()
}
