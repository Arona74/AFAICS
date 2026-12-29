package com.afaics.render;

import java.util.Map;
import java.util.TreeMap;

/** Which pieces of a graphics buffer are free. */
final class Pieces {
   /** Where, how long. */
   private final TreeMap<Integer, Integer> free = new TreeMap<>();

   /** The first free piece this long, taken; -1: none. */
   int take(int length) {
      for (Map.Entry<Integer, Integer> piece : this.free.entrySet()) {
         if (piece.getValue() >= length) {
            int at = piece.getKey();
            int left = piece.getValue() - length;
            this.free.remove(at);
            if (left > 0) {
               this.free.put(at + length, left);
            }

            return at;
         }
      }

      return -1;
   }

   /** Free from now on. */
   void give(int at, int length) {
      if (length == 0) {
         return;
      }

      Map.Entry<Integer, Integer> before = this.free.lowerEntry(at);
      if (before != null && before.getKey() + before.getValue() == at) {
         at = before.getKey();
         length += before.getValue();
      }

      Integer after = this.free.remove(at + length);
      this.free.put(at, length + (after == null ? 0 : after));
   }
}
