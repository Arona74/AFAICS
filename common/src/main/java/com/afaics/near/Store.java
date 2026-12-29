package com.afaics.near;

import com.afaics.Afaics;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.zip.CRC32;

/**
 * One dimension's packed chunks on disk: a file per 32 x 32 of them, which begins with a table of where each one is. New
 * ones go at the end and their line in the table last, so a crash loses at most the newest; a file half wasted is written
 * again. Any thread; one of its own does the writing. (Not file channels: a thread interrupted in one closes it.)
 */
final class Store {
   private static final int SIDE = 32;
   /** A line: where, how long, its CRC, where it came from, the generator's version. */
   private static final int LINE = 20;
   private static final int TABLE = SIDE * SIDE * LINE;
   private static final int OPEN = 48;

   record Kept(byte[] packed, byte source, int version) {
   }

   private record Write(int x, int z, Kept chunk) {
   }

   private static final class Region {
      final Path path;
      final RandomAccessFile file;
      final byte[] lines = new byte[TABLE];
      final ByteBuffer table = ByteBuffer.wrap(this.lines);
      long end;
      long used;

      Region(Path path) throws IOException {
         this.path = path;
         this.file = new RandomAccessFile(path.toFile(), "rw");
         if (this.file.length() < TABLE) {
            this.file.setLength(TABLE);
         }

         this.file.seek(0);
         this.file.readFully(this.lines);
         this.end = this.file.length();
         for (int i = 0; i < SIDE * SIDE; i++) {
            this.used += this.table.getInt(i * LINE + 4);
         }
      }

      Kept read(int i) throws IOException {
         int at = this.table.getInt(i * LINE);
         int length = this.table.getInt(i * LINE + 4);
         if (length <= 0 || (long)at + length > this.file.length()) {
            return null;
         }

         byte[] data = new byte[length];
         this.file.seek(at);
         this.file.readFully(data);
         return crc(data) != this.table.getInt(i * LINE + 8) ? null : new Kept(data, (byte)this.table.getInt(i * LINE + 12), this.table.getInt(i * LINE + 16));
      }

      void write(int i, Kept chunk) throws IOException {
         this.used += chunk.packed.length - this.table.getInt(i * LINE + 4);
         this.file.seek(this.end);
         this.file.write(chunk.packed);

         this.table.putInt(i * LINE, (int)this.end).putInt(i * LINE + 4, chunk.packed.length).putInt(i * LINE + 8, crc(chunk.packed)).putInt(i * LINE + 12, chunk.source)
            .putInt(i * LINE + 16, chunk.version);
         this.file.seek(i * LINE);
         this.file.write(this.lines, i * LINE, LINE);
         this.end += chunk.packed.length;
      }

      private static int crc(byte[] data) {
         CRC32 crc = new CRC32();
         crc.update(data);
         return (int)crc.getValue();
      }
   }

   private final Path folder;
   private final Names names;
   private final Map<Long, Region> regions = new LinkedHashMap<>(16, 0.75F, true);
   private final LinkedBlockingQueue<Write> queue = new LinkedBlockingQueue<>();
   /** Not written yet: read from here. */
   private final Map<Long, Kept> waiting = new ConcurrentHashMap<>();
   private final Thread writer;
   private volatile boolean closed;
   private boolean failed;

   Store(Path folder, Names names) throws IOException {
      this.folder = folder;
      this.names = names;
      Files.createDirectories(folder);
      this.writer = new Thread(this::run, "AFAICS disk");
      this.writer.setDaemon(true);
      this.writer.start();
   }

   private static long key(int x, int z) {
      return (long)x << 32 | z & 0xFFFFFFFFL;
   }

   Kept read(int x, int z) {
      Kept kept = this.waiting.get(key(x, z));
      if (kept != null) {
         return kept;
      }

      synchronized (this.regions) {
         try {
            Region region = this.region(x >> 5, z >> 5, false);
            return region == null ? null : region.read((z & 31) * SIDE + (x & 31));
         } catch (IOException failure) {
            this.fail(failure);
            return null;
         }
      }
   }

   void write(int x, int z, Kept chunk) {
      this.waiting.put(key(x, z), chunk);
      this.queue.add(new Write(x, z, chunk));
   }

   private Region region(int x, int z, boolean make) throws IOException {
      Region region = this.regions.get(key(x, z));
      if (region == null) {
         Path path = this.folder.resolve(x + "." + z + ".land");
         if (this.closed && !make || !make && !Files.exists(path)) {
            return null;
         }

         if (this.regions.size() >= OPEN) {
            var oldest = this.regions.entrySet().iterator();
            oldest.next().getValue().file.close();
            oldest.remove();
         }

         region = new Region(path);
         this.regions.put(key(x, z), region);
      }

      return region;
   }

   private void run() {
      try {
         while (true) {
            Write write = this.queue.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (write == null) {
               if (this.closed) {
                  break;
               }

               continue;
            }

            try {
               this.names.save();
               synchronized (this.regions) {
                  Region region = this.region(write.x >> 5, write.z >> 5, true);
                  region.write((write.z & 31) * SIDE + (write.x & 31), write.chunk);
                  if (region.end > 1 << 22 && region.end - TABLE > region.used * 2) {
                     this.again(region, key(write.x >> 5, write.z >> 5));
                  }
               }
            } catch (IOException failure) {
               this.fail(failure);
            }

            this.waiting.remove(key(write.x, write.z), write.chunk);
         }
      } catch (InterruptedException stopped) {
         // Closing.
      }

      synchronized (this.regions) {
         for (Region region : this.regions.values()) {
            try {
               region.file.close();
            } catch (IOException failure) {
               this.fail(failure);
            }
         }

         this.regions.clear();
      }
   }

   /** The file without what was replaced in it. */
   private void again(Region old, long key) throws IOException {
      Path path = old.path.resolveSibling(old.path.getFileName() + ".new");
      Files.deleteIfExists(path);
      Region made = new Region(path);
      for (int i = 0; i < SIDE * SIDE; i++) {
         Kept chunk = old.read(i);
         if (chunk != null) {
            made.write(i, chunk);
         }
      }

      made.file.close();
      old.file.close();
      this.regions.remove(key);
      Files.move(path, old.path, StandardCopyOption.REPLACE_EXISTING);
   }

   private void fail(IOException failure) {
      if (!this.failed) {
         this.failed = true;
         Afaics.LOG.error("Far land could not be read or written in {}; more of these are not logged", this.folder, failure);
      }
   }

   /** Writes what is waiting, then stops. */
   void close() {
      this.closed = true;
   }

   /** Waits for the last of it to be written. */
   void join(long millis) throws InterruptedException {
      this.writer.join(millis);
   }
}
