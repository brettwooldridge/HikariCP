/*
 * Copyright (C) 2013 Brett Wooldridge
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
import com.zaxxer.hikari.mocks.StubDataSource;
import org.junit.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Regression test for issue #2453: close() during lazy pool start must not
 * leave a running pool behind.
 */
public class CloseDuringLazyStartTest
{
   @Test
   public void closeDuringLazyStartLeavesNoRunningPool() throws Exception
   {
      final CountDownLatch creating = new CountDownLatch(1);
      final CountDownLatch proceed = new CountDownLatch(1);

      final HikariDataSource ds = new HikariDataSource();
      ds.setMinimumIdle(0);
      ds.setMaximumPoolSize(1);
      ds.setDataSource(new StubDataSource() {
         @Override
         public Connection getConnection() throws SQLException
         {
            creating.countDown();
            try {
               proceed.await(10, SECONDS);
            }
            catch (InterruptedException e) {
               Thread.currentThread().interrupt();
            }
            return super.getConnection();
         }
      });

      final Thread starter = new Thread(() -> {
         try {
            ds.getConnection().close();
         }
         catch (SQLException e) {
            // Only the pool state is under test.
         }
      });
      starter.start();
      assertTrue(creating.await(5, SECONDS));

      ds.close();
      proceed.countDown();
      starter.join(SECONDS.toMillis(10));

      assertTrue(ds.isClosed());
      assertFalse("pool started during close() is still running", ds.isRunning());
   }
}
