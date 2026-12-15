package com.zaxxer.hikari.pool;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;

import org.junit.Test;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.mocks.StubDataSource;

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
