package com.carcontroller.app.ui.screens

// =====================================================================
// TracksScreen.kt — [TRACKS-v20] «مسیرها» (فایل‌های Location)
// ---------------------------------------------------------------------
// به درخواست کاربر:
//  • چک‌باکس «مسیرها» در منوی GPS — وقتی روشن است هر چرخهٔ استارت تا خاموشی
//    خودرو یک مسیر است: استارت = مبدأ، خاموشی = مقصد، بین آن‌ها هر ۳۰ ثانیه
//    یک نقطه. فایل‌ها Location1 … Location100 در حافظهٔ دستگاه ذخیره می‌شوند
//    و پس از ۱۰۰ فایل، قدیمی‌ها (از Location1) چرخشی پاک می‌شوند.
//  • انتخاب هر فایل سه گزینه باز می‌کند: ذخیره‌سازی (به حافظهٔ اپ + پاک از
//    دستگاه) | پاک کردن (از حافظهٔ دستگاه) | نمایش در نقشه (مبدأ→مقصد روی
//    Map Site انتخابی).
//  • نمایش در نقشه: ابتدا از وای‌فای دستگاه جدا می‌شود تا گوشی به اینترنت
//    سیم‌کارت (mobile data) برود و سپس مسیر باز می‌شود.
// =====================================================================

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.carcontroller.app.AppModel
import com.carcontroller.app.Prefs
import com.carcontroller.app.bool
import com.carcontroller.app.int
import com.carcontroller.app.obj
import com.carcontroller.app.str
import com.carcontroller.app.ui.BackLink
import com.carcontroller.app.ui.BtnWeb
import com.carcontroller.app.ui.CC
import com.carcontroller.app.ui.HintWeb
import com.carcontroller.app.ui.InfoBox
import com.carcontroller.app.ui.PageH1
import com.carcontroller.app.ui.StatusMsg
import com.carcontroller.app.ui.SwitchRowWeb
import com.carcontroller.app.ui.WarningBox
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

// ---------------------------------------------------------------
// مدل یک فایل مسیر (خلاصهٔ فهرست)
// ---------------------------------------------------------------
data class TrackFile(
    val file: Int,             // شمارهٔ فایل (1..100) → نام Location<file>
    val startLat: Double,
    val startLng: Double,
    val endLat: Double,
    val endLng: Double,
    val points: Int            // تعداد نقاط ۳۰ ثانیه‌ای مابین مبدأ/مقصد
)

// ---------------------------------------------------------------
// حافظهٔ نرم‌افزار (SharedPreferences) — فایل‌های «ذخیره‌شده در اپ».
// کلید: track_<file> مقدار: JSON کامل مسیر. مستقل از حافظهٔ ESP32-S3؛
// با «پاک کردن» از دستگاه حذف نمی‌شوند.
// ---------------------------------------------------------------
object TracksStore {
    private const val PREFIX = "track_"

    fun save(file: Int, json: JSONObject) {
        Prefs.sp.edit().putString(PREFIX + file, json.toString()).apply()
    }

    fun savedIds(): List<Int> {
        val out = ArrayList<Int>()
        Prefs.sp.all.keys.forEach { k ->
            if (k.startsWith(PREFIX)) {
                k.removePrefix(PREFIX).toIntOrNull()?.let { out.add(it) }
            }
        }
        return out.sorted()
    }

    fun load(file: Int): JSONObject? =
        Prefs.sp.getString(PREFIX + file, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
}

/** ساخت لینک مسیر مبدأ→مقصد بر اساس Map Site انتخابی دستگاه
 *  Google: مسیریابی رسمی api=1 | نشان: لینک رسمی nshn.ir | بلد: نقشهٔ وب بلد */
fun trackRouteUrl(site: Int, sLat: Double, sLng: Double, eLat: Double, eLng: Double): String {
    val o = String.format(Locale.US, "%.6f,%.6f", sLat, sLng)
    val d = String.format(Locale.US, "%.6f,%.6f", eLat, eLng)
    return when (site) {
        1 -> "https://nshn.ir?origin=$o&destination=$d&vehicle=d"
        2 -> "https://balad.ir/maps?origin=$o&destination=$d"
        else -> "https://maps.google.com/maps/dir/?api=1&origin=$o&destination=$d"
    }
}

private fun fmt(v: Double): String =
    if (v != 0.0) String.format(Locale.US, "%.5f", v) else "—"

private fun mapSiteName(): String = when (AppModel.state.gpsSite) {
    1 -> "نشان"; 2 -> "بلد"; else -> "Google Maps"
}

// ---------------------------------------------------------------
// صفحهٔ «مسیرها» — از منوی تنظیمات GPS باز می‌شود
// ---------------------------------------------------------------
@Composable
fun TracksScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = AppModel.state

    var enabled by remember { mutableStateOf(s.tracksEnabled) }
    var recording by remember { mutableStateOf(s.tracksRecording) }
    var files by remember { mutableStateOf<List<TrackFile>>(emptyList()) }
    var savedIds by remember { mutableStateOf(TracksStore.savedIds()) }
    var loading by remember { mutableStateOf(true) }
    var msg by remember { mutableStateOf("") }
    var msgOk by remember { mutableStateOf<Boolean?>(null) }
    // فایلی که برایش شیت سه‌گزینه‌ای باز است (null = بسته)
    var actionFor by remember { mutableStateOf<TrackFile?>(null) }

    // بازخوانی فهرست فایل‌ها از دستگاه
    fun reload() {
        scope.launch {
            loading = true
            val r = AppModel.tracksList()
            if (r == null) {
                msg = "✖ دریافت فهرست مسیرها ممکن نشد (دستگاه در دسترس نیست)"
                msgOk = false
            } else {
                enabled = r.bool("enabled")
                recording = r.bool("recording")
                val arr = r.optJSONArray("files")
                val list = ArrayList<TrackFile>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        list.add(
                            TrackFile(
                                file = o.int("file"),
                                startLat = o.str("slat").toDoubleOrNull() ?: 0.0,
                                startLng = o.str("slng").toDoubleOrNull() ?: 0.0,
                                endLat = o.str("elat").toDoubleOrNull() ?: 0.0,
                                endLng = o.str("elng").toDoubleOrNull() ?: 0.0,
                                points = o.int("n")
                            )
                        )
                    }
                }
                files = list
                savedIds = TracksStore.savedIds()
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    SettingsScaffold("", nav, back = false) {
        PageH1("🛣️ مسیرها (Location)")

        // ---------- چک‌باکس «مسیرها» ----------
        SwitchRowWeb("ضبط مسیرها (استارت = مبدأ، خاموشی = مقصد)", enabled, { on ->
            enabled = on
            scope.launch {
                val r = AppModel.setTracksEnabled(on)
                msg = r
                msgOk = !r.contains("✖")
            }
        })
        HintWeb(
            "وقتی فعال باشد: به محض روشن شدن خودرو، محل استارت به‌عنوان مبدأ ثبت می‌شود؛ " +
            "تا خاموش شدن خودرو هر ۳۰ ثانیه یک نقطهٔ مسیر ذخیره می‌شود و محل خاموشی، مقصد است. " +
            "هر سفر در یک فایل Location1، Location2 و … در حافظهٔ دستگاه ذخیره می‌شود."
        )

        // ---------- وضعیت ضبط + شمارش ----------
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
                .background(CC.cardBg, RoundedCornerShape(12.dp))
                .border(1.dp, CC.inputBorder, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (recording) "● در حال ضبط مسیر" else "○ ضبط فعال نیست",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = if (recording) CC.ok else CC.label,
                modifier = Modifier.weight(1f)
            )
            Text(
                "${files.size}/${if (s.tracksMax > 0) s.tracksMax else 100} فایل",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = CC.text
            )
        }

        // هشدار نزدیک شدن به ظرفیت (۹۹ فایل)
        if (files.size >= 99) {
            WarningBox(
                "⚠️ حافظهٔ مسیرها تقریباً پر است (${files.size}/100). " +
                "با سفرهای جدید، فایل‌های قدیمی از Location1 به بعد خودکار پاک می‌شوند؛ " +
                "در صورت نیاز آن‌ها را ذخیره یا پاک کنید."
            )
        }

        // ---------- فهرست فایل‌های دستگاه ----------
        Text(
            "فایل‌های دستگاه (ESP32-S3)",
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = CC.text,
            modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)
        )

        if (loading) {
            Text("در حال دریافت…", fontSize = 14.sp, color = CC.label)
        } else if (files.isEmpty()) {
            InfoBox("هنوز فایل مسیری ذخیره نشده است. چک‌باکس بالا را روشن کنید و با خودرو سفر کنید.")
        } else {
            LazyColumn(Modifier.height((files.size.coerceAtMost(8) * 66).dp)) {
                items(files, key = { it.file }) { f ->
                    TrackRow(f, savedIds.contains(f.file)) { actionFor = f }
                }
            }
        }

        // ---------- فایل‌های ذخیره‌شده در اپ ----------
        if (savedIds.isNotEmpty()) {
            Text(
                "ذخیره‌شده در حافظهٔ نرم‌افزار (مستقل از دستگاه)",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = CC.text,
                modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)
            )
            LazyColumn(Modifier.height((savedIds.size.coerceAtMost(8) * 62).dp)) {
                items(savedIds, key = { it }) { id ->
                    val t = TracksStore.load(id)
                    SavedTrackRow(
                        id,
                        t?.obj("start")?.optDouble("lat") ?: 0.0,
                        t?.obj("start")?.optDouble("lng") ?: 0.0,
                        t?.obj("end")?.optDouble("lat") ?: 0.0,
                        t?.obj("end")?.optDouble("lng") ?: 0.0
                    ) {
                        scope.launch { openRouteOnMap(ctx, id) }
                    }
                }
            }
            HintWeb("فایل‌های ذخیره‌شده با پاک شدن از حافظهٔ دستگاه از بین نمی‌روند؛ «نمایش در نقشه» هرکدام با Map Site انتخابی باز می‌شود.")
        }

        StatusMsg(msg, msgOk)

        BtnWeb("🔄 بازخوانی فهرست", CC.primary) { reload() }
        BackLink("← بازگشت به منوی تنظیمات") { nav.popBackStack() }
    }

    // ---------- شیت سه‌گزینه‌ای برای فایل انتخاب‌شده ----------
    actionFor?.let { f ->
        TrackActionsSheet(
            file = f,
            onSave = {
                actionFor = null
                scope.launch {
                    // ۱) دانلود کامل فایل از دستگاه ۲) ذخیره در حافظهٔ اپ ۳) پاک از حافظهٔ دستگاه
                    val r = AppModel.downloadTrack(f.file)
                    if (r == null) {
                        msg = "✖ دریافت فایل Location${f.file} ممکن نشد"
                        msgOk = false
                    } else {
                        TracksStore.save(f.file, r)
                        val del = AppModel.tracksDelete(f.file)
                        msg = if (del.contains("✖"))
                            "ذخیره در اپ انجام شد اما پاک کردن از دستگاه ناموفق بود: $del"
                        else
                            "✔ Location${f.file} در حافظهٔ نرم‌افزار ذخیره و از حافظهٔ دستگاه پاک شد"
                        msgOk = !del.contains("✖")
                        reload()
                    }
                }
            },
            onDelete = {
                actionFor = null
                scope.launch {
                    // پیامک مبدأ/مقصد خودکار توسط دستگاه به شماره‌های مجاز ارسال می‌شود
                    val r = AppModel.tracksDelete(f.file)
                    msg = r
                    msgOk = !r.contains("✖")
                    reload()
                }
            },
            onShow = {
                scope.launch { openFileOnMap(ctx, f) }
                actionFor = null
            },
            onDismiss = { actionFor = null }
        )
    }
}

/** ردیف یک فایل دستگاه */
@Composable
private fun TrackRow(f: TrackFile, savedInApp: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(CC.cardBg, RoundedCornerShape(12.dp))
            .border(1.dp, CC.inputBorder, RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Location${f.file}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = CC.text
                )
                if (savedInApp) {
                    Spacer(Modifier.width(6.dp))
                    Text("💾", fontSize = 12.sp)
                }
            }
            Text(
                "مبدأ: ${fmt(f.startLat)},${fmt(f.startLng)} • مقصد: ${fmt(f.endLat)},${fmt(f.endLng)} • ${f.points} نقطه",
                fontSize = 12.sp,
                color = CC.label,
                lineHeight = 17.sp
            )
        }
        Text("◀", fontSize = 15.sp, color = CC.primary, fontWeight = FontWeight.Bold)
    }
}

/** ردیف فایل ذخیره‌شدهٔ اپ (کلیک = نمایش در نقشه) */
@Composable
private fun SavedTrackRow(
    file: Int,
    sLat: Double, sLng: Double, eLat: Double, eLng: Double,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(CC.cardBg, RoundedCornerShape(12.dp))
            .border(1.dp, CC.ok, RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "Location$file (ذخیره‌شده)",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = CC.text
            )
            Text(
                "مبدأ: ${fmt(sLat)},${fmt(sLng)} • مقصد: ${fmt(eLat)},${fmt(eLng)}",
                fontSize = 12.sp,
                color = CC.label
            )
        }
        Text("🗺️", fontSize = 15.sp)
    }
}

/** دیالوگ سه‌گزینه‌ای هر فایل: ذخیره‌سازی | پاک کردن | نمایش در نقشه */
@Composable
private fun TrackActionsSheet(
    file: TrackFile,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onShow: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CC.surface,
        shape = RoundedCornerShape(18.dp),
        title = { Text("Location${file.file}", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CC.text) },
        text = {
            Column {
                Text("مبدأ: ${fmt(file.startLat)}, ${fmt(file.startLng)}", fontSize = 13.sp, color = CC.labelDark)
                Text("مقصد: ${fmt(file.endLat)}, ${fmt(file.endLng)}", fontSize = 13.sp, color = CC.labelDark)
                Text(
                    "نقاط ثبت‌شده: ${file.points}",
                    fontSize = 13.sp, color = CC.labelDark,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                BtnWeb("💾 ذخیره‌سازی (به حافظهٔ نرم‌افزار + پاک از دستگاه)", CC.green, onClick = onSave)
                BtnWeb("🗑 پاک کردن (فقط از حافظهٔ دستگاه)", CC.red, onClick = onDelete)
                BtnWeb("🗺️ نمایش در نقشه (${mapSiteName()})", CC.primary, onClick = onShow)
            }
        },
        confirmButton = {},
        dismissButton = {}
    )
}

// ---------------------------------------------------------------
// منطق «نمایش در نقشه» — خروج از وای‌فای دستگاه و باز کردن مسیر
// ---------------------------------------------------------------

/** نمایش فایل دستگاه روی نقشه:
 *  ۱) اگر وصل به وای‌فای دستگاه هستیم، ابتدا از آن جدا می‌شویم تا گوشی به
 *     اینترنت سیم‌کارت (mobile data) برود — طبق درخواست کاربر.
 *  ۲) سپس لینک مسیر مبدأ→مقصد با Map Site انتخابی باز می‌شود. */
suspend fun openFileOnMap(ctx: Context, f: TrackFile) {
    disconnectFromCarWifi(ctx)
    val url = trackRouteUrl(AppModel.state.gpsSite, f.startLat, f.startLng, f.endLat, f.endLng)
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Exception) {
        AppModel.showToast("برنامه‌ای برای باز کردن نقشه پیدا نشد")
    }
}

/** نمایش فایل ذخیره‌شدهٔ اپ روی نقشه — همان فرآیند خروج از وای‌فای */
suspend fun openRouteOnMap(ctx: Context, file: Int) {
    val t = TracksStore.load(file) ?: return
    disconnectFromCarWifi(ctx)
    val sLat = t.obj("start")?.optDouble("lat") ?: 0.0
    val sLng = t.obj("start")?.optDouble("lng") ?: 0.0
    val eLat = t.obj("end")?.optDouble("lat") ?: 0.0
    val eLng = t.obj("end")?.optDouble("lng") ?: 0.0
    val url = trackRouteUrl(AppModel.state.gpsSite, sLat, sLng, eLat, eLng)
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Exception) {
        AppModel.showToast("برنامه‌ای برای باز کردن نقشه پیدا نشد")
    }
}

/**
 * [TRACKS-v20] جدا شدن از وای‌فای اکسس‌پوینت خودرو:
 * اگر شبکهٔ فعلی همان SSID دستگاه است، با WifiManager.disconnect() از آن جدا
 * می‌شویم (بدون حذف شبکه) تا اندروید به اینترنت سیم‌کارت (mobile data) برگردد.
 * این API با مجوز عادی CHANGE_WIFI_STATE کار می‌کند. اگر جدا شدن ممکن نشد،
 * پنل اینترنت اندروید باز می‌شود تا کاربر یک‌باره وای‌فای را قطع کند.
 */
fun disconnectFromCarWifi(ctx: Context) {
    try {
        @Suppress("DEPRECATION")
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE)
            as? android.net.wifi.WifiManager ?: return
        val ssid = AppModel.state.apSsid.removePrefix("\"").removeSuffix("\"")
        @Suppress("DEPRECATION")
        val cur = wm.connectionInfo?.ssid?.removePrefix("\"")?.removeSuffix("\"")
        // فقط وقتی جدا شویم که به وای‌فای خودِ دستگاه وصلیم (وای‌فای خانه دست نمی‌زنیم)
        if (ssid.isNotEmpty() && cur == ssid) {
            @Suppress("DEPRECATION")
            val ok = wm.disconnect()
            if (!ok) {
                ctx.startActivity(
                    Intent(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    } catch (_: Exception) { }
}
