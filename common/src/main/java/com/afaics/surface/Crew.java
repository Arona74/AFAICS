package com.afaics.surface;

import com.afaics.Afaics;

/** The threads that make a world's far land. */
public final class Crew {
   /** Does one piece of work; false: there is none now. thread: 0 to the number of threads less one. */
   @FunctionalInterface
   public interface Job {
      boolean run(int thread) throws InterruptedException;
   }

   private final Thread[] threads;
   private volatile boolean closed;

   /** end: run once all threads have stopped, on the last one's. */
   public Crew(int threads, Job job, Runnable end) {
      this.threads = new Thread[threads];
      java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(threads);
      for (int t = 0; t < threads; t++) {
         int number = t;
         this.threads[t] = new Thread(() -> {
            try {
               this.work(number, job);
            } finally {
               if (left.decrementAndGet() == 0) {
                  // (Closing woke it with an interrupt, which would stop its writing.)
                  Thread.interrupted();
                  end.run();
               }
            }
         }, "AFAICS land " + t);
         this.threads[t].setDaemon(true);
         this.threads[t].setPriority(Thread.MIN_PRIORITY + 1);
      }

      for (Thread thread : this.threads) {
         thread.start();
      }
   }

   private void work(int number, Job job) {
      int failures = 0;
      while (!this.closed) {
         try {
            if (!job.run(number)) {
               Thread.sleep(10L);
            }
         } catch (InterruptedException | java.util.concurrent.CancellationException closing) {
            // Closed, or looked at again above.
         } catch (RuntimeException | LinkageError failure) {
            if (!this.closed && ++failures <= 3) {
               Afaics.LOG.error("Far land: a piece of work failed", failure);
            }
         }
      }
   }

   public int size() {
      return this.threads.length;
   }

   /** They finish what they are at and stop. */
   public void close() {
      this.closed = true;
      for (Thread thread : this.threads) {
         thread.interrupt();
      }
   }

   public boolean closed() {
      return this.closed;
   }
}
