/*
 * Copyright (C) 2026 Brett Wooldridge
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.zaxxer.hikari.pool;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.mocks.StubConnection;
import com.zaxxer.hikari.mocks.StubDataSource;
import org.junit.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.zaxxer.hikari.pool.TestElf.newHikariConfig;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Two threads closing the same Connection must run the per-borrow cleanup, and return the
 * pool entry, exactly once.
 */
public class ConnectionCloseRaceTest
{
   @Test
   public void testConcurrentCloseRunsCleanupOnce() throws Exception
   {
      final var dataSource = new GatedDataSource();

      final var config = newHikariConfig();
      config.setMinimumIdle(1);
      config.setMaximumPoolSize(1);
      config.setAutoCommit(false);
      config.setDataSource(dataSource);

      try (var ds = new HikariDataSource(config)) {
         final var connection = ds.getConnection();
         try (var statement = connection.createStatement()) {
            statement.execute("SELECT 1"); // leaves the commit state dirty, so close() rolls back
         }

         // park the first close() inside the cleanup, past the check it shares with the second one
         final var failure = new AtomicReference<Throwable>();
         final var closer = new Thread(() -> {
            try {
               connection.close();
            }
            catch (Throwable t) {
               failure.set(t);
            }
         }, "closer");

         closer.start();
         assertTrue("first close() did not reach the connection cleanup",
                    dataSource.parked.await(5, TimeUnit.SECONDS));

         // second close() of the same Connection, while the first one is still in the cleanup
         connection.close();

         dataSource.release.countDown();
         closer.join(TimeUnit.SECONDS.toMillis(5));

         assertNull("first close() failed", failure.get());
         assertEquals("rollback issued once per borrow", 1, dataSource.rollbacks.get());
         assertEquals("warnings cleared once per borrow", 1, dataSource.clearWarnings.get());
      }
   }

   /**
    * Hands out connections whose clearWarnings() blocks the first caller, which is the last thing
    * ProxyConnection.close() does before it returns the entry to the pool.
    */
   private static class GatedDataSource extends StubDataSource
   {
      final CountDownLatch parked = new CountDownLatch(1);
      final CountDownLatch release = new CountDownLatch(1);
      final AtomicInteger rollbacks = new AtomicInteger();
      final AtomicInteger clearWarnings = new AtomicInteger();

      @Override
      public Connection getConnection() throws SQLException
      {
         return new StubConnection() {
            @Override
            public void rollback()
            {
               rollbacks.incrementAndGet();
            }

            @Override
            public void clearWarnings() throws SQLException
            {
               if (clearWarnings.incrementAndGet() == 1) {
                  parked.countDown();
                  try {
                     release.await();
                  }
                  catch (InterruptedException e) {
                     Thread.currentThread().interrupt();
                  }
               }
            }
         };
      }
   }
}
