package com.oxydroid.game;

import android.content.Context;
import android.net.Uri;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A DLC ZIP (SteamDownloadSpike.forDlcs: OxygenNotIncluded_DLC_&lt;ids&gt;_build&lt;build&gt;.zip in
 * /Download/OxyDroid) added to an instance: its files go into the game folder, where the DLC content
 * lives (OxygenNotIncluded_Data/StreamingAssets/...), and its DLC ids join the instance's DLC list
 * (GameInstance.DLC_LIST), which unlocks them at the next launch.
 *
 * A ZIP without that list is refused, so a game or mod ZIP picked here by mistake is not unpacked over
 * the game. The ZIP should come from the same game build as the instance: its name carries the build.
 */
public final class DlcZip {

    private DlcZip() {}

    /** Progress of an install: bytes written so far, of {@code total} (-1 when unknown). */
    public interface Progress {
        void onProgress(long done, long total);
    }

    /** Adds the DLC ZIP at {@code uri} to {@code gi}; returns the DLC ids it brought. */
    public static List<Integer> install(Context context, Uri uri, GameInstance gi) throws IOException {
        return install(context, uri, gi, null);
    }

    /**
     * As above, telling {@code progress} (any thread) how far it is. A ZIP on the phone's storage
     * (file:// — the DLC download's own) is read through its index: the DLC list straight away, and
     * the total size known. Anything else (a picked document) goes as a stream: the list must come
     * before the content is unpacked, which it does first in the launcher's own ZIPs; an older ZIP
     * with the list further in costs a pass over what comes before it.
     */
    public static List<Integer> install(Context context, Uri uri, GameInstance gi, Progress progress) throws IOException {
        long start = android.os.SystemClock.elapsedRealtime();
        File gameDir = new File(gi.getGamePath());
        String root = gameDir.getCanonicalPath() + File.separator;
        Sink sink = new Sink(gameDir, root, progress);
        List<Integer> ids;
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
            try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(uri.getPath())) {
                ZipEntry list = zf.getEntry(GameInstance.DLC_LIST);
                ids = list == null ? null : parseIds(readAll(zf.getInputStream(list)));
                checkIds(ids);
                long total = 0;
                for (java.util.Enumeration<? extends ZipEntry> en = zf.entries(); en.hasMoreElements(); ) {
                    long size = en.nextElement().getSize();
                    if (size > 0) total += size;
                }
                sink.total = total;
                for (java.util.Enumeration<? extends ZipEntry> en = zf.entries(); en.hasMoreElements(); ) {
                    ZipEntry e = en.nextElement();
                    if (sink.wants(e)) try (InputStream in = zf.getInputStream(e)) { sink.write(e, in); }
                }
            }
        } else {
            // First pass: is it a DLC ZIP at all, and which DLCs (the first entry in our own ZIPs).
            ids = null;
            try (ZipInputStream zin = open(context, uri)) {
                for (ZipEntry e; (e = zin.getNextEntry()) != null; ) {
                    if (!e.isDirectory() && name(e).equals(GameInstance.DLC_LIST)) {
                        ids = parseIds(readAll(zin));
                        break;
                    }
                }
            }
            checkIds(ids);
            try (ZipInputStream zin = open(context, uri)) {
                for (ZipEntry e; (e = zin.getNextEntry()) != null; )
                    if (sink.wants(e)) sink.write(e, zin);
            }
        }
        GameInstance.addDlcFiles(gameDir, sink.written);
        TreeSet<Integer> all = new TreeSet<>(gi.dlcs());
        all.addAll(ids);
        GameInstance.writeDlcList(gameDir, all);
        android.util.Log.i("OxyDroid/DlcZip", "DLC " + ids + " added to " + gi.getName() + ": "
                + sink.written.size() + " files, " + (sink.done >> 20) + " MB in "
                + (android.os.SystemClock.elapsedRealtime() - start) / 1000.0 + " s ("
                + ("file".equals(uri.getScheme()) ? "indexed" : "stream") + ")");
        return ids;
    }

    private static void checkIds(List<Integer> ids) throws IOException {
        if (ids == null || ids.isEmpty())
            throw new IOException("this is not a DLC ZIP from OxyDroid (it has no " + GameInstance.DLC_LIST + ")");
    }

    /** Writes the entries into the game folder, counting bytes for the progress. */
    private static final class Sink {
        final File gameDir;
        final String root;
        final Progress progress;
        final byte[] buf = new byte[1 << 16];
        final List<String> written = new ArrayList<>();
        long total = -1, done, reported;

        Sink(File gameDir, String root, Progress progress) {
            this.gameDir = gameDir; this.root = root; this.progress = progress;
        }

        boolean wants(ZipEntry e) {
            String rel = name(e);
            return !rel.isEmpty() && !rel.equals(GameInstance.DLC_LIST) && !rel.equals(GameInstance.DLC_FILES);
        }

        void write(ZipEntry e, InputStream in) throws IOException {
            String rel = name(e);
            File out = new File(gameDir, rel);
            if (!out.getCanonicalPath().startsWith(root)) throw new IOException("unsafe entry " + rel);
            if (e.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                out.mkdirs();
                return;
            }
            File parent = out.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs())
                throw new IOException("cannot create " + parent);
            try (OutputStream os = new FileOutputStream(out)) {
                for (int n; (n = in.read(buf)) > 0; ) {
                    os.write(buf, 0, n);
                    done += n;
                    if (progress != null && done - reported >= (4 << 20)) {
                        reported = done;
                        progress.onProgress(done, total);
                    }
                }
            }
            written.add(rel);
        }
    }

    /**
     * The instance's DLCs (their files, GameInstance.DLC_FILES, and their list) as a DLC ZIP, the same
     * shape as a DLC download's, for install() into this or another instance. Returns the DLC ids.
     */
    public static List<Integer> export(GameInstance gi, OutputStream rawOut) throws IOException {
        List<Integer> ids = gi.dlcs();
        List<String> files = gi.dlcFiles();
        if (ids.isEmpty() || files.isEmpty())
            throw new IOException("this instance has no recorded DLC files: install its DLCs again (from Steam or a DLC ZIP) to export them");
        File gameDir = new File(gi.getGamePath());
        byte[] buf = new byte[1 << 16];
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new java.io.BufferedOutputStream(rawOut, 1 << 16))) {
            StringBuilder list = new StringBuilder();
            for (Integer id : ids) list.append(id).append('\n');
            zip.putNextEntry(new ZipEntry(GameInstance.DLC_LIST));
            zip.write(list.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (String rel : files) {
                File f = new File(gameDir, rel);
                if (!f.isFile()) continue;
                zip.putNextEntry(new ZipEntry(rel));
                try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                    for (int n; (n = in.read(buf)) > 0; ) zip.write(buf, 0, n);
                }
                zip.closeEntry();
            }
        }
        return ids;
    }

    private static ZipInputStream open(Context context, Uri uri) throws IOException {
        InputStream in = context.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("cannot open " + uri);
        return new ZipInputStream(new BufferedInputStream(in, 1 << 16));
    }

    private static String name(ZipEntry e) {
        String n = e.getName().replace('\\', '/');
        while (n.startsWith("/")) n = n.substring(1);
        return n;
    }

    private static String readAll(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        byte[] buf = new byte[4096];
        for (int n; (n = in.read(buf)) > 0; ) sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
        return sb.toString();
    }

    private static List<Integer> parseIds(String text) {
        List<Integer> ids = new ArrayList<>();
        for (String line : text.split("\n")) {
            try { if (!line.trim().isEmpty()) ids.add(Integer.parseInt(line.trim())); } catch (NumberFormatException ignored) { }
        }
        return ids;
    }
}
