package app.klabs.kinetry.diet

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.RoomDatabase
import app.klabs.kinetry.diet.data.pack.FoodPackDatabase
import java.io.File

/**
 * Tester (D1): builds a small food pack with Room itself (same schema, FTS4 content-sync triggers and identity
 * hash as the app), from rows copied from the published data-v1 pack. Used where the 10-food fixture lacks the
 * foods a search case needs (peanuts next to moong, toned milk next to chai, the dal family).
 */
object TestFoodPack {
    data class Row(val id: String, val nameEn: String, val nameHi: String?, val nameHiFold: String?, val aliases: String, val popularity: Int, val quality: Int)

    private fun row(id: String, en: String, hi: String?, hiFold: String?, aliases: String, popularity: Int, quality: Int) =
        Row(id, en, hi, hiFold, aliases, popularity, quality)

    /** Verbatim from food-base-v1-s1.db (data-v1): names, folded Hindi, search words, popularity, quality. */
    val REAL_ROWS = listOf(
        row("kin:roti", "Roti / chapati (plain)", "रोटी", "रोटी", "roti / chapati (plain) chapati chapatti phulka fulka rotli poli chapathi चपाती फुलका", 1000, 5),
        row("kin:white-bread", "White bread", "सफ़ेद ब्रेड", "सफेद ब्रेड", "white bread bread sandwich bread double roti डबल रोटी", 600, 5),
        row("kin:bajra-roti", "Bajra roti", "बाजरे की रोटी", "बाजरे की रोटी", "bajra roti bajre ki roti bajra bhakri bajra rotla बाजरा रोटी", 500, 5),
        row("kin:steamed-rice", "Steamed rice (plain)", "सादा चावल", "सादा चावल", "steamed rice (plain) rice chawal plain rice boiled rice bhaat annam sadam चावल भात", 1000, 5),
        row("kin:idli", "Idli", "इडली", "इडली", "idli idly iddli rice idli", 880, 5),
        row("kin:dal-tadka", "Dal tadka", "दाल तड़का", "दाल तडका", "dal tadka daal tadka dal tarka tadka dal yellow dal tadke wali dal", 960, 5),
        row("kin:toor-dal-plain", "Toor dal (plain, boiled)", "अरहर दाल (सादी)", "अरहर दाल (सादी)", "toor dal (plain, boiled) toor dal tuvar dal arhar dal tur dal plain dal daal dal pappu varan तूर दाल", 950, 5),
        row("kin:moong-dal", "Moong dal (yellow)", "मूंग दाल", "मूंग दाल", "moong dal (yellow) moong dal mung dal moong ki dal yellow moong dal pesara pappu", 850, 5),
        row("kin:moong-dal-chilla", "Moong dal chilla", "मूंग दाल चीला", "मूंग दाल चीला", "moong dal chilla moong chilla moong dal cheela dal chilla", 500, 5),
        row("kin:moong-sprouts-salad", "Moong sprouts salad", "अंकुरित मूंग सलाद", "अंकुरित मूंग सलाद", "moong sprouts salad sprouts sprouts salad moong sprouts ankurit moong sprouted moong chaat", 500, 5),
        row("kin:masoor-dal", "Masoor dal", "मसूर दाल", "मसूर दाल", "masoor dal masur dal red lentil dal lal masoor musur dal", 500, 5),
        row("kin:chana-dal", "Chana dal", "चना दाल", "चना दाल", "chana dal chane ki dal bengal gram dal cholar dal senagapappu", 500, 5),
        row("kin:dal-chawal", "Dal chawal (1 plate)", "दाल चावल", "दाल चावल", "dal chawal (1 plate) dal chawal dal rice daal chawal dal bhaat varan bhaat pappu annam", 820, 5),
        row("kin:roasted-peanuts", "Roasted peanuts", "भुनी मूंगफली", "भुनी मूंगफली", "roasted peanuts peanuts moongphali mungfali groundnuts shengdana", 730, 5),
        row("kin:masala-chai", "Chai (milk tea with sugar)", "चाय", "चाय", "chai (milk tea with sugar) chai tea masala chai adrak chai cutting chai doodh wali chai चाय", 950, 5),
        row("kin:milk-toned", "Milk, toned (3% fat)", "टोंड दूध", "टोंड दूध", "milk, toned (3% fat) toned milk milk doodh dudh दूध", 920, 5),
        row("usda:174256", "Mung beans (moong), dry", null, null, "mung beans, mature seeds, raw", 100, 3),
        row("cofid:15-641", "Curry, chick pea dhal, homemade", null, null, "", 0, 2),
    )

    /**
     * [Row.aliases] plus the Hinglish key of every Latin word of the aliases and the names that differs from the
     * word, as the pack builder adds them since data-v2 (tools/diet-data/pipeline/select_foods.py `aliases_for`):
     * search matches on keys only, so a pack without them would miss "chawal" (key "chaval").
     */
    fun withKeys(r: Row): String {
        val words = (r.aliases + " " + r.nameEn.lowercase()).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        val tokens = r.aliases.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toMutableSet()
        val keys = mutableListOf<String>()
        for (w in words) {
            val k = app.klabs.kinetry.core.text.HindiFold.hinglish(w)
            if (k != w && tokens.add(k)) keys += k
        }
        return (listOf(r.aliases) + keys).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** A Room-made FoodPackDatabase file holding [rows]; returns its bytes. */
    fun build(context: Context, rows: List<Row> = REAL_ROWS): ByteArray {
        val f = File(context.cacheDir, "tester-pack-${System.nanoTime()}.db")
        val db = Room.databaseBuilder(context, FoodPackDatabase::class.java, f.absolutePath)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .allowMainThreadQueries()
            .build()
        val w = db.openHelper.writableDatabase
        rows.forEachIndexed { i, r ->
            w.insert("food", SQLiteDatabase.CONFLICT_ABORT, ContentValues().apply {
                put("id", r.id); put("source", r.id.substringBefore(':').replace("kin", "kinetry")); put("sourceId", r.id.substringAfter(':'))
                put("nameEn", r.nameEn); put("nameHi", r.nameHi); put("nameHiFold", r.nameHiFold); putNull("nameHiLatn")
                put("aliases", withKeys(r)); put("foodGroup", "OTHER"); put("dietTag", "VEG"); put("isDish", 1); put("isLiquid", 0)
                putNull("densityGPerMl"); put("kcal", 100.0); put("proteinG", 5.0); put("carbsG", 15.0); put("fatG", 2.0); put("fibreG", 1.0)
                putNull("sugarG"); putNull("sodiumMg"); putNull("satFatG"); putNull("kcalLow"); putNull("kcalHigh"); putNull("oilGPer100g")
                put("quality", r.quality); put("popularity", r.popularity); put("defaultPortionId", i + 1)
            })
            w.insert("portion", SQLiteDatabase.CONFLICT_ABORT, ContentValues().apply {
                put("id", i + 1); put("foodId", r.id); put("unit", "katori"); putNull("sizeTag"); put("labelEn", "1 katori"); put("labelHi", "1 कटोरी"); put("grams", 150.0)
            })
        }
        w.insert("pack_info", SQLiteDatabase.CONFLICT_ABORT, ContentValues().apply { put("key", "packId"); put("value", "food-base") })
        db.close()
        return f.readBytes().also { f.delete(); File(f.path + "-journal").delete() }
    }
}
