package com.afaics.surface;

import com.afaics.Afaics;

/**
 * The threads that make a world's far land. Only one that rests or waits is ever interrupted: a thread interrupted while it
 * reads a file closes it for everybody, and that may be the jar of another mod, whose land we run (its trees were then gone
 * until the game was started again).
 */
public final class Crew {
   /** Does one piece of work; false: there is none now. thread: 0 to the number of threads less one. */
   @FunctionalInterface
   public interface Job {
      boolean run(int thread) throws InterruptedException;
   }

   private final Thread[] threads;
   private volatile boolean closed;
   /** Those that may be interrupted now. */
   private final java.util.Set<Thread> resting = new java.util.HashSet<>();
   private final int size;
   /** One for each that works: the others wait for a server's answer. */
   private final java.util.concurrent.Semaphore working;
   private static final ThreadLocal<Crew> OF = new ThreadLocal<>();

   /** size: how many work at once; waiting: threads more, for {@link #waits}; end: run once all have stopped, on the last one's. */
   public Crew(int size, int waiting, Job job, Runnable end) {
      this.size = size;
      this.working = new java.util.concurrent.Semaphore(size);
      int threads = size + waiting;
      this.threads = new Thread[threads];
      java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(threads);
      for (int t = 0; t < threads; t++) {
         int number = t;
         this.threads[t] = new Thread(() -> {
            try {
               OF.set(this);
               this.work(number, job);
            } finally {
               if (left.decrementAndGet() == 0) {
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
            this.rest(() -> {
               this.working.acquire();
               return null;
            });
            boolean any;
            try {
               any = job.run(number);
            } finally {
               this.working.release();
            }

            if (!any) {
               this.rest(() -> {
                  Thread.sleep(10L);
                  return null;
               });
            }
         } catch (InterruptedException | java.util.concurrent.CancellationException closing) {
            // Closed, or looked at again above.
         } catch (RuntimeException | LinkageError failure) {
            if (!this.closed && ++failures <= 3) {
               Afaics.LOG.error("Far land: a piece of work failed", failure);
            }
         } catch (Exception never) {
            throw new IllegalStateException(never);
         }
      }
   }

   /** Waits, and {@link #close} ends it: only here. */
   private <T> T rest(java.util.concurrent.Callable<T> wait) throws Exception {
      Thread thread = Thread.currentThread();
      synchronized (this.resting) {
         if (this.closed) {
            throw new InterruptedException("closed");
         }

         this.resting.add(thread);
      }

      try {
         return wait.call();
      } finally {
         synchronized (this.resting) {
            this.resting.remove(thread);
            // (Closed just as the wait was over: what follows must not see it.)
            Thread.interrupted();
         }
      }
   }

   /** How many work at once. */
   public int size() {
      return this.size;
   }

   /** Waits, and another thread of the crew may work meanwhile. */
   public static <T> T waits(java.util.concurrent.Callable<T> wait) throws Exception {
      Crew crew = OF.get();
      if (crew == null) {
         return wait.call();
      }

      crew.working.release();
      try {
         return crew.rest(wait);
      } finally {
         crew.working.acquireUninterruptibly();
      }
   }

   /** They finish what they are at and stop. */
   public void close() {
      synchronized (this.resting) {
         this.closed = true;
         this.resting.forEach(Thread::interrupt);
      }
   }

   public boolean closed() {
      return this.closed;
   }
}
