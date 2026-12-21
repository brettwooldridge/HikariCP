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

import static com.zaxxer.hikari.pool.TestElf.newHikariConfig;
import static com.zaxxer.hikari.pool.TestElf.getPool;
import static com.zaxxer.hikari.pool.TestElf.setConfigUnitTest;
import static com.zaxxer.hikari.pool.TestElf.setSlf4jLogLevel;
import static com.zaxxer.hikari.pool.TestElf.setSlf4jTargetStream;
import static com.zaxxer.hikari.util.UtilityElf.createInstance;
import static com.zaxxer.hikari.util.UtilityElf.getTransactionIsolation;
import static com.zaxxer.hikari.util.UtilityElf.quietlySleep;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.apache.logging.log4j.Level;
import org.junit.Test;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * @author Brett Wooldridge
 */
public class MiscTest
{
   @Test
   public void testLogWriter() throws SQLException
   {
      HikariConfig config = newHikariConfig();
      config.setMinimumIdle(0);
      config.setMaximumPoolSize(4);
      config.setDataSourceClassName("com.zaxxer.hikari.mocks.StubDataSource");
      setConfigUnitTest(true);

      try (HikariDataSource ds = new HikariDataSource(config)) {
         PrintWriter writer = new PrintWriter(System.out);
         ds.setLogWriter(writer);
         assertSame(writer, ds.getLogWriter());
         assertEquals("testLogWriter", config.getPoolName());
      }
      finally
      {
         setConfigUnitTest(false);
      }
   }

   @Test
   public void testInvalidIsolation()
   {
      try {
         getTransactionIsolation("INVALID");
         fail();
      }
      catch (Exception e) {
         assertTrue(e instanceof IllegalArgumentException);
      }
   }

   @Test
   public void testCreateInstance()
   {
      try {
         createInstance("invalid", null);
         fail();
      }
      catch (RuntimeException e) {
         assertTrue(e.getCause() instanceof ClassNotFoundException);
      }
   }

   @Test
   public void testLeakDetection() throws Exception
   {
      ByteArrayOutputStream baos = new ByteArrayOutputStream();
      try (PrintStream ps = new PrintStream(baos, true)) {
         setSlf4jTargetStream(Class.forName("com.zaxxer.hikari.pool.ProxyLeakTask"), ps);
         setConfigUnitTest(true);

         HikariConfig config = newHikariConfig();
         config.setMinimumIdle(0);
         config.setMaximumPoolSize(4);
         config.setThreadFactory(Executors.defaultThreadFactory());
         config.setMetricRegistry(null);
         config.setLeakDetectionThreshold(TimeUnit.SECONDS.toMillis(1));
         config.setDataSourceClassName("com.zaxxer.hikari.mocks.StubDataSource");

         try (HikariDataSource ds = new HikariDataSource(config)) {
            setSlf4jLogLevel(HikariPool.class, Level.DEBUG);
            getPool(ds).logPoolState();

            try (Connection connection = ds.getConnection()) {
               quietlySleep(SECONDS.toMillis(4));
               connection.close();
               quietlySleep(SECONDS.toMillis(1));
               ps.close();
               String s = new String(baos.toByteArray());
               assertNotNull("Exception string was null", s);
               assertTrue("Expected exception to contain 'Connection leak detection' but contains *" + s + "*", s.contains("Connection leak detection"));
            }
         }
         finally
         {
            setConfigUnitTest(false);
            setSlf4jLogLevel(HikariPool.class, Level.INFO);
         }
      }
   }

   @Test
   public void testLeakReportedAfterCancelIsNotContradicted() throws Exception
   {
      final CountDownLatch inLog = new CountDownLatch(1);
      final CountDownLatch release = new CountDownLatch(1);
      final ByteArrayOutputStream baos = new ByteArrayOutputStream() {
         @Override
         public void write(byte[] b, int off, int len) {
            inLog.countDown();
            try {
               release.await(10, SECONDS);
            }
            catch (InterruptedException e) {
               Thread.currentThread().interrupt();
            }
            super.write(b, off, len);
         }
      };
      final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
      final ExecutorService closer = Executors.newSingleThreadExecutor();
      try (PrintStream ps = new PrintStream(baos, true)) {
         setSlf4jTargetStream(ProxyLeakTask.class, ps);
         setSlf4jLogLevel(ProxyLeakTask.class, Level.INFO);
         final ProxyLeakTask task = new ProxyLeakTask(new PoolEntry(stubConnection(), null, false, false));
         task.schedule(scheduler, 0);
         assertTrue("leak task never reached the logger", inLog.await(10, SECONDS));
         closer.submit(task::cancel).get(10, SECONDS);
         release.countDown();
         scheduler.shutdown();
         assertTrue(scheduler.awaitTermination(10, SECONDS));
      }
      finally {
         release.countDown();
         closer.shutdownNow();
         scheduler.shutdownNow();
         setSlf4jTargetStream(ProxyLeakTask.class, System.out);
         setSlf4jLogLevel(ProxyLeakTask.class, Level.WARN);
      }
      final String out = baos.toString();
      final int leaked = out.indexOf("Connection leak detection triggered");
      final int unleaked = out.indexOf("(unleaked)");
      assertTrue("expected the leak report in *" + out + "*", leaked >= 0);
      assertTrue("expected the unleaked report after the leak report in *" + out + "*", unleaked > leaked);
      assertEquals("duplicate unleaked report in *" + out + "*", unleaked, out.lastIndexOf("(unleaked)"));
   }

   @Test
   public void testLeakCancelBeforeRunLogsNothing() throws Exception
   {
      final ByteArrayOutputStream baos = new ByteArrayOutputStream();
      final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
      try (PrintStream ps = new PrintStream(baos, true)) {
         setSlf4jTargetStream(ProxyLeakTask.class, ps);
         setSlf4jLogLevel(ProxyLeakTask.class, Level.INFO);
         final ProxyLeakTask task = new ProxyLeakTask(new PoolEntry(stubConnection(), null, false, false));
         task.schedule(scheduler, 60_000);
         task.cancel();
         task.run();
      }
      finally {
         scheduler.shutdownNow();
         setSlf4jTargetStream(ProxyLeakTask.class, System.out);
         setSlf4jLogLevel(ProxyLeakTask.class, Level.WARN);
      }
      assertEquals("", baos.toString());
   }

   private Connection stubConnection()
   {
      return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> "stubConnection");
   }
}
