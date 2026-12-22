package pl.slashclient.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import java.io.IOException
import java.net.URL
import java.text.NumberFormat
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

// Cosmetics, the shop for Sparks, achievements and invites, as the server tells of them; the screens are in CosmeticPages.kt and RewardPages.kt.

private fun number(n: Int) = NumberFormat.getIntegerInstance().format(n)

/** "1 Iskra", "3 Iskry", "12 Iskier": Sparks are earned by playing, never bought. */
internal fun sparks(n: Int) = "${number(n)} " + t(
    when { n == 1 -> "Iskra"; n % 10 in 2..4 && n % 100 !in 12..14 -> "Iskry"; else -> "Iskier" },
    if (n == 1) "Spark" else "Sparks",
)

/** Short, for a price on an item. */
internal fun sparkAmount(n: Int) = "✦ ${number(n)}"

/** With a sign in front: something came in or went out. */
internal fun change(n: Int) = (if (n < 0) "−" else "+") + sparks(kotlin.math.abs(n))

/** The text of a thing in the player's language: the server sends `name` and `nameEn`. */
internal fun JSONObject.both(key: String): String = optString(key).let { t(it, optString("${key}En").ifEmpty { it }) }

/** An older server may not send it: then there are none. */
internal fun JSONObject.list(key: String) = optJSONArray(key)?.objects().orEmpty()

/** Something that can be worn. */
class Cosmetic(j: JSONObject) {
    val id: String = j.getString("id")
    val slot: String = j.getString("slot")
    val name: String = j.optString("name").ifEmpty { id }
    /** The player may put it on now. */
    val available = j.optBoolean("available")
    val price = j.optInt("price")
    val forSale = !available && price > 0 && !j.optBoolean("owned")
    private val rank: String = j.optString("rank")
    private val supporter = j.optInt("supporter") > 0
    private val hint = j.both("hint")

    /** How to get one the player does not have. */
    fun how() = when {
        forSale -> t("W sklepie za ${sparks(price)}.", "In the shop for ${sparks(price)}.")
        rank.isNotEmpty() -> t("Tylko dla osób z rangą.", "Only for people with a rank.")
        supporter -> t("Dla wspierających projekt.", "For supporters of the project.")
        hint.isNotEmpty() -> hint
        else -> t("Ekskluzywne, przyznaje administrator.", "Exclusive, given by an administrator.")
    }
}

/** Items of several kinds that go together. */
class CosmeticSet(j: JSONObject, all: List<Cosmetic>) {
    val name = j.both("name")
    val parts = j.getJSONObject("parts").let { p -> p.keys().asSequence().toList().mapNotNull { slot -> all.find { it.slot == slot && it.id == p.getString(slot) } } }
}

/** Everything there is, and what this account can do with it. */
class Catalog(j: JSONObject) {
    val items = j.list("items").map(::Cosmetic).filter { c -> Cosmetics.slots.any { it.first == c.slot } }
    val sets = j.list("sets").map { CosmeticSet(it, items) }.filter { it.parts.isNotEmpty() }
    /** Null for a player who is not signed in, and on a server without Sparks. */
    val balance = j.optJSONObject("wallet")?.optInt("balance")
}

/** Where a picture of an item is on the server, and the part to show, measured as if the picture were `of` wide; the whole picture when that is 0. */
class Cut(val path: String, val of: Int = 0, val x: Int = 0, val y: Int = 0, val w: Int = 0, val h: Int = 0, val pair: Boolean = false)

object Cosmetics {
    /** In the order of the launcher on a PC, each with its sign. */
    val slots get() = listOf(
        "cape" to t("Peleryna", "Cape"), "wings" to t("Skrzydła", "Wings"), "elytra" to "Elytra", "trail" to t("Ślad", "Trail"), "aura" to "Aura", "pet" to t("Pupil", "Pet"),
        "hat" to t("Na głowę", "Hat"), "top" to t("Ubranie", "Clothing"), "kill" to t("Efekt zabójstwa", "Kill effect"), "suit" to t("Strój", "Suit"), "shield" to t("Tarcza", "Shield"),
        "weapon" to t("Skórka broni", "Weapon skin"), "shoes" to t("Buty", "Shoes"), "hands" to t("Dłonie", "Hands"), "face" to t("Twarz", "Face"), "ears" to t("Uszy i rogi", "Ears & horns"),
        "back" to t("Na plecy", "Back"), "tail" to t("Ogon", "Tail"), "ring" to t("Krąg pod stopami", "Ring"), "move" to t("Efekt ruchu", "Movement effect"), "spray" to "Spray", "prop" to t("Rekwizyt", "Prop"),
    )

    private val ownPets = setOf("duszek_haze", "pet_wheelbarrow", "pet_wheelbarrow_autumn")
    private val movingRings = setOf("ring_runes", "ring_flame", "ring_rainbow", "ring_galaxy", "ring_toxic")

    /** Null for effects made of the game's own particles: those get a sign. */
    fun picture(slot: String, id: String) = when (slot) {
        "cape" -> Cut("capes/$id", 64, 1, 1, 10, 16)
        // the back of one wing, twice: the second one mirrored
        "wings", "elytra" -> Cut("$slot/$id", 64, 34, 2, 12, 20, true)
        "hat", "top", "shoes", "hands", "face", "ears" -> Cut("clothing/icon/$id")
        "suit" -> Cut("suits/icon/$id")
        "back", "tail" -> Cut("gear/icon/$id")
        "prop" -> Cut("props/icon/$id")
        "pet" -> Cut(if (id in ownPets) "pets/icon/$id" else "mc/item/${id}_spawn_egg")
        "shield" -> Cut("held/$id", 64, 1, 1, 12, 22)
        "weapon" -> Cut("held/$id")
        "spray" -> Cut("spray/$id")
        "ring" -> Cut(if (id in movingRings) "rings/${id}_0" else "rings/$id", 2, 0, 0, 1, 1)
        else -> null
    }

    /** Small pictures, all of them together a few MB, so a turned page does not download them again. */
    private val kept = ConcurrentHashMap<String, Bitmap>()

    fun load(server: String, cut: Cut): Bitmap? = kept[cut.path] ?: try {
        whole(server, cut.path)?.let { b ->
            if (cut.of == 0) return@let b
            val k = b.width / cut.of
            val part = Bitmap.createBitmap(b, cut.x * k, cut.y * k, cut.w * k, cut.h * k)
            if (!cut.pair) part else Bitmap.createBitmap(part.width * 2, part.height, Bitmap.Config.ARGB_8888).also { two ->
                Canvas(two).run {
                    drawBitmap(part, part.width.toFloat(), 0f, null)
                    drawBitmap(part, Matrix().apply { setScale(-1f, 1f, part.width / 2f, 0f) }, null)
                }
            }
        }?.also { kept[cut.path] = it }
    } catch (e: IOException) {
        null
    }

    /** The whole picture, for the cape on the player. */
    fun whole(server: String, path: String): Bitmap? = URL("$server/vendor/$path.png").openStream().use { BitmapFactory.decodeStream(it) }

    /** What is worn: by the whole account, or by one Minecraft character that has a set of its own. */
    fun worn(me: JSONObject, character: String): Map<String, String> {
        val own = me.list("minecraft").find { it.optString("uuid") == character }?.optJSONObject("loadout")
        val set = own ?: JSONObject((me.optJSONObject("loadout") ?: JSONObject()).toString()).put("cape", me.optString("cape"))
        return set.keys().asSequence().associateWith { set.optString(it) }.filterValues { it.isNotEmpty() }
    }

    /** The request that puts these on; an empty id takes that kind off. */
    fun request(parts: Map<String, String>, character: String) = JSONObject().apply {
        if (character.isNotEmpty()) put("character", character)
        parts["cape"]?.let { put("cape", it) }
        (parts - "cape").takeIf { it.isNotEmpty() }?.let { put("loadout", JSONObject(it)) }
    }
}

/** Signs the server names in Font Awesome's words. */
object Signs {
    private val codes = (
        "anchor f13d,arrow-up f062,award f559,bag-shopping f290,binoculars f1e5,bolt f0e7,bolt-lightning e0b7,bomb f1e2,book f02d,book-open f518,box-open f49e," +
        "bug f188,bullhorn f0a1,burst e4dc,cake-candles f1fd,calendar-check f274,calendar-days f073,calendar-week f784,camera f030,cat f6be,certificate f0a3," +
        "champagne-glasses f79f,check-to-slot f772,chess-rook f447,circle f111,circle-dot f192,circle-notch f1ce,clock f017,cloud f0c2,cloud-moon f6c3," +
        "cloud-sun f6c4,code f121,coins f51e,comment f075,comments f086,compass f14e,crosshairs f05b,crow f520,crown f521,cube f1b2,dice f522,dolly f472," +
        "dove f4ba,dragon f6d5,droplet f043,dungeon f6d9,explosion e4e9,eye f06e,face-sad-tear f5b4,feather f52d,feather-pointed f56b,fire f06d," +
        "fire-flame-curved f7e4,fire-flame-simple f46a,fish f578,flag f024,flag-checkered f11e,flask f0c3,frog f52e,gamepad f11b,gem f3a5,ghost f6e2,gift f06b," +
        "glasses f530,guitar f7a6,hammer f6e3,hand-sparkles e05d,handshake f2b5,hat-cowboy f8c0,hat-wizard f6e8,headphones f025,heart f004,heart-crack f7a9," +
        "hourglass-half f252,house-chimney e3af,icicles f7ad,image f03e,infinity f534,key f084,leaf f06c,lightbulb f0eb,list-check f0ae,location-arrow f124," +
        "location-dot f3c5,lock f023,map f279,mask f6fa,medal f5a2,meteor f753,mitten f7b5,moon f186,mountain f6fc,mug-hot f7b6,music f001,paintbrush f1fc," +
        "palette f53f,paw f1b0,people-group e533,person-hiking f6ec,person-running f70c,plane-arrival f5af,puzzle-piece f12e,question 3f,ribbon f4d6,ring f70b," +
        "rocket f135,scroll f70e,seedling f4d8,server f233,share-nodes f1e0,shield f132,shield-halved f3ed,shirt f553,shoe-prints f54b,skull f54c," +
        "skull-crossbones f714,smog f75f,snowflake f2dc,socks f696,spa f5bb,spray-can f5bd,star f005,sun f185,tree f1bb,trophy f091,umbrella-beach f5ca," +
        "user-astronaut f4fb,user-group f500,user-plus f234,users f0c0,video f03d,wand-magic-sparkles e2ca,wand-sparkles f72b,water f773"
    ).split(',').associate { it.substringBefore(' ') to it.substringAfter(' ').toInt(16).toChar().toString() }

    /** Items without a picture. */
    private val items = (
        "hearts heart,sparks bolt,snow snowflake,notes music,flames fire,clouds cloud,stars star,bubbles circle,emerald gem,soulfire fire-flame-curved," +
        "crits burst,witch flask,ink droplet,ash smog,feathers feather,leaves_fall leaf,enchant book-open,portal circle-notch,cherry spa,souls ghost," +
        "royal crown,glow lightbulb,magic hat-wizard,amber droplet,sculk ghost,spores seedling,nautilus water,tears face-sad-tear,fireflies lightbulb," +
        "leaves_gold leaf,leaves_autumn leaf,infernal fire-flame-simple,frostaura snowflake,lightning bolt-lightning,blood droplet,heartburst heart-crack," +
        "firework wand-magic-sparkles,soulrise fire-flame-curved,enderpoof eye,confetti champagne-glasses,blast explosion,shatter icicles,coins coins," +
        "ghost ghost,flamering ring,move_steps shoe-prints,move_jump cloud,move_landing burst,move_arrows location-arrow,move_sprint bolt," +
        "move_bubbles circle-dot,move_petals spa"
    ).split(',').associate { it.substringBefore(' ') to it.substringAfter(' ') }

    fun of(name: String) = codes[name.removePrefix("fa-")] ?: Icon.TROPHY
    fun item(slot: String, id: String) = of(items[id] ?: when (slot) { "kill" -> "skull-crossbones"; "move" -> "person-running"; else -> "star" })
}

/** What the server says when something was earned, as the title and text of a notification; null when there is nothing to say. */
internal fun rewardNews(e: JSONObject): Pair<String, String>? {
    val sparks = e.optInt("sparks")
    val week = e.optString("period") == "weekly"
    fun paid(n: Int) = if (n > 0) change(n) else t("Zobacz w SlashClient.", "See it in SlashClient.")
    return when (e.optString("type")) {
        // one of many at once: the summary that follows says it
        "achievement" -> e.optJSONObject("achievement")?.takeIf { !e.optBoolean("quiet") }?.let { t("Osiągnięcie odblokowane: ", "Achievement unlocked: ") + it.both("name") to paid(it.optInt("sparks")) }
        "achievements-summary" -> t("Odblokowano osiągnięcia: ", "Achievements unlocked: ") + e.optInt("count") to paid(sparks)
        "challenge" -> e.optJSONObject("challenge")?.let { t("Wyzwanie ukończone: ", "Challenge completed: ") + it.both("name") to paid(it.optInt("sparks")) }
        "challenges-bonus" -> (if (week) t("Wszystkie wyzwania tygodnia ukończone!", "All of this week's challenges completed!") else t("Wszystkie wyzwania dnia ukończone!", "All of today's challenges completed!")) to paid(sparks)
        "referral" -> e.optJSONObject("friend")?.optString("name")?.takeIf { e.optString("status") == "counted" }?.let { t("Zaproszenie zaliczone: $it", "Invite counted: $it") to paid(sparks) }
        else -> null
    }
}

/** A friend's invite code as typed or pasted, also from the link /z/CODE. */
internal fun inviteCode(typed: String) = (Regex("/z/([A-Za-z0-9_-]+)").find(typed)?.groupValues?.get(1) ?: typed).uppercase().filter { it in 'A'..'Z' || it in '0'..'9' || it == '_' }.take(32)

/** "3 d 4 h", "2 h 5 min": how long until new challenges. */
internal fun timeLeft(ms: Long): String {
    val m = (ms / 60_000).coerceAtLeast(1)
    return if (m >= 1440) "${m / 1440} d ${m % 1440 / 60} h" else if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}
