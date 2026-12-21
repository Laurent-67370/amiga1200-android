package io.github.laurent67370.amiga1200

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/** Mon AROS : AROS libre personnalisé (message d'accueil, invite MonAROS>, tiroir Perso), fabriqué et publié par la
 *  version web (dossier monaros/ du site). Téléchargé une fois dans files/monaros, puis démarré comme un disque dur
 *  avec son propre Kickstart AROS, sur un A1200 avec 68030 et 8 Mo de Fast, comme dans la version web. */
object MonAros {
    /** Adresse donnée à EmuActivity (EXTRA_HDF_URI) : redémarrage et « Reprendre » passent par le même chemin */
    const val URI = "monaros:"
    const val NAME = "Mon AROS.hdf"
    private const val BASE = "https://laurent-67370.github.io/amiga1200/monaros/"

    class Info(val version: String, val mo: Int)

    private fun dir(ctx: Context) = File(ctx.filesDir, "monaros").apply { mkdirs() }
    private fun hdf(ctx: Context) = File(dir(ctx), "disque.hdf")
    private fun versionFile(ctx: Context) = File(dir(ctx), "version.txt")

    /** Version installée, ou "" */
    fun installed(ctx: Context): String =
        if (hdf(ctx).exists()) try { versionFile(ctx).readText().trim() } catch (_: Exception) { "" } else ""

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 30000 }

    /** Dernière version publiée (fil à part), ou null sans connexion */
    fun remote(): Info? = try {
        val c = open(BASE + "version.json")
        val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        Info(o.getString("version"), o.optInt("mo", 63))
    } catch (e: Exception) { Native.log("Mon AROS : version introuvable ($e)"); null }

    /** Téléchargement (fil à part) : Kickstart, extension, puis disque ; [progress] reçoit le pourcentage du disque.
     *  Le disque remplace le précédent (et ses fichiers) seulement une fois complet. */
    fun download(ctx: Context, info: Info, progress: (Int) -> Unit): Boolean = try {
        val d = dir(ctx)
        fetch("rom.bin.gz", File(d, "rom.bin"), null)
        fetch("ext.bin.gz", File(d, "ext.bin"), null)
        fetch("disque.hdf.gz", hdf(ctx), progress)
        versionFile(ctx).writeText(info.version)
        true
    } catch (e: Exception) { Native.log("Mon AROS : téléchargement interrompu ($e)"); false }

    private fun fetch(name: String, dest: File, progress: ((Int) -> Unit)?) {
        val c = open(BASE + name)
        if (c.responseCode != 200) throw java.io.IOException("$name : ${c.responseCode}")
        val total = c.contentLengthLong
        var got = 0L; var last = -1
        val counting = object : FilterInputStream(c.inputStream) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n > 0 && total > 0 && progress != null) {
                    got += n
                    val p = (got * 100 / total).toInt().coerceAtMost(99)
                    if (p != last) { last = p; progress(p) }
                }
                return n
            }
        }
        val tmp = File(dest.path + ".part")
        GZIPInputStream(counting as InputStream, 65536).use { i -> tmp.outputStream().use { o -> i.copyTo(o, 65536) } }
        if (!tmp.renameTo(dest)) { dest.delete(); if (!tmp.renameTo(dest)) throw java.io.IOException("$name : enregistrement impossible") }
    }

    /** Configuration de Mon AROS (même machine que le profil du disque dans la version web), ou null s'il manque */
    fun config(ctx: Context, s: Settings): String? {
        val d = dir(ctx)
        val rom = File(d, "rom.bin"); val ext = File(d, "ext.bin"); val hd = hdf(ctx)
        if (!rom.exists() || !ext.exists() || !hd.exists()) return null
        val l = mutableListOf(
            "quickstart=A1200,0",
            "kickstart_rom_file=${rom.path}",
            "kickstart_ext_rom_file=${ext.path}",
            "nr_floppies=2", "floppy1type=0",
            "fastmem_size=8",
            "cpu_model=68030", "fpu_model=68882", "cpu_24bit_addressing=false", "cpu_multiplier=8",
            // Vitesse maximale, comme le profil du disque dans la version web : à la vitesse d'un vrai 68030, AROS met
            // près d'une minute à charger son système (écran gris vide en attendant)
            "cpu_speed=max", "cpu_cycle_exact=false", "cpu_memory_cycle_exact=false",
            "cycle_exact=false", "cpu_compatible=false",
            "ntsc=${s.ntsc}", "gfx_resolution=hires",
            "hardfile2=rw,DH0:${hd.path},0,0,0,512,0,,uae0"
        )
        // SHARED: pour échanger des fichiers avec Android (programmes du 68k Trainer, par exemple)
        if (s.shared) l += "filesystem2=rw,DH${Disks.MAX_HDS}:SHARED:${Config.sharedDir(ctx).path},-128"
        val f = File(ctx.filesDir, "cfg/amiga.uae")
        f.parentFile?.mkdirs()
        f.writeText(l.joinToString("\n") + "\n")
        Native.log("Mon AROS ${installed(ctx)}, configuration :\n" + l.joinToString("\n"))
        return f.path
    }
}
