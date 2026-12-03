/*
 * Copyright (C) 2013, 2014 Brett Wooldridge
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
import static com.zaxxer.hikari.pool.TestElf.newHikariDataSource;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.mocks.StubConnection;
import com.zaxxer.hikari.mocks.StubDataSource;
import com.zaxxer.hikari.util.UtilityElf;

public class ConnectionStateTest
{
   @Test
   public void testAutoCommit() throws SQLException
   {
      try (HikariDataSource ds = newHikariDataSource()) {
         ds.setAutoCommit(true);
         ds.setMinimumIdle(1);
         ds.setMaximumPoolSize(1);
         ds.setConnectionTestQuery("VALUES 1");
         ds.setDataSourceClassName("com.zaxxer.hikari.mocks.StubDataSource");
         ds.addDataSourceProperty("user", "bar");
         ds.addDataSourceProperty("password", "secret");
         ds.addDataSourceProperty("url", "baf");
         ds.addDataSourceProperty("loginTimeout", "10");

         try (Connection connection = ds.getConnection()) {
            Connection unwrap = connection.unwrap(Connection.class);
            connection.setAutoCommit(false);
            connection.close();

            assertTrue(unwrap.getAutoCommit());
         }
      }
   }

   @Test
   public void testTransactionIsolation() throws SQLException
   {
      try (HikariDataSource ds = newHikariDataSource()) {
         ds.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
         ds.setMinimumIdle(1);
         ds.setMaximumPoolSize(1);
         ds.setConnectionTestQuery("VALUES 1");
         ds.setDataSourceClassName("com.zaxxer.hikari.mocks.StubDataSource");

         try (Connection connection = ds.getConnection()) {
            Connection unwrap = connection.unwrap(Connection.class);
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_UNCOMMITTED);
            connection.close();

            assertEquals(Connection.TRANSACTION_READ_COMMITTED, unwrap.getTransactionIsolation());
         }
      }
   }

   @Test
   public void testIsolation() throws Exception
   {
      HikariConfig config = newHikariConfig();
      config.setDataSourceClassName("com.zaxxer.hikari.mocks.StubDataSource");
      config.setTransactionIsolation("TRANSACTION_REPEATABLE_READ");
      config.validate();

      int transactionIsolation = UtilityElf.getTransactionIsolation(config.getTransactionIsolation());
      assertSame(Connection.TRANSACTION_REPEATABLE_READ, transactionIsolation);
   }

   @Test
   public void testTransactionIsolationAfterConnectionFailure() throws SQLException
   {
      checkIsolationAfterFailure("08S01", null, Connection.TRANSACTION_READ_COMMITTED);
   }

   @Test
   public void testConfiguredTransactionIsolationAfterConnectionFailure() throws SQLException
   {
      checkIsolationAfterFailure("08S01", "TRANSACTION_SERIALIZABLE", Connection.TRANSACTION_SERIALIZABLE);
   }

   @Test
   public void testTransactionIsolationAfterOtherFailure() throws SQLException
   {
      checkIsolationAfterFailure("42000", null, Connection.TRANSACTION_READ_COMMITTED);
   }

   @Test
   public void testConfiguredTransactionIsolationWithUnsupportedDetection() throws SQLException
   {
      Connection physicalConnection = new StubConnection() {
         @Override
         public int getTransactionIsolation() throws SQLException
         {
            throw new SQLFeatureNotSupportedException();
         }
      };

      try (HikariDataSource ds = newHikariDataSource()) {
         ds.setInitializationFailTimeout(-1);
         ds.setMinimumIdle(0);
         ds.setMaximumPoolSize(1);
         ds.setConnectionTimeout(5000);
         ds.setTransactionIsolation("TRANSACTION_SERIALIZABLE");
         ds.setDataSource(new StubDataSource() {
            @Override
            public Connection getConnection()
            {
               return physicalConnection;
            }
         });

         try (Connection connection = ds.getConnection()) {
            assertSame(physicalConnection, connection.unwrap(Connection.class));
         }
      }
   }

   private void checkIsolationAfterFailure(String sqlState, String configuredIsolation, int expectedIsolation) throws SQLException
   {
      AtomicInteger closeCount = new AtomicInteger();
      Connection failedConnection = new StubConnection() {
         @Override
         public int getTransactionIsolation() throws SQLException
         {
            throw new SQLException("Isolation query failed", sqlState);
         }

         @Override
         public void setTransactionIsolation(int level) throws SQLException
         {
            throw new SQLException("Connection is not usable", sqlState);
         }

         @Override
         public void close()
         {
            closeCount.incrementAndGet();
         }
      };

      AtomicInteger connectionCount = new AtomicInteger();
      try (HikariDataSource ds = newHikariDataSource()) {
         ds.setInitializationFailTimeout(-1);
         ds.setMinimumIdle(0);
         ds.setMaximumPoolSize(1);
         ds.setConnectionTimeout(5000);
         ds.setTransactionIsolation(configuredIsolation);
         ds.setDataSource(new StubDataSource() {
            @Override
            public Connection getConnection() throws SQLException
            {
               return connectionCount.incrementAndGet() == 1 ? failedConnection : DriverManager.getConnection("jdbc:h2:mem:isolation");
            }
         });

         try (Connection connection = ds.getConnection(); Statement statement = connection.createStatement()) {
            assertEquals(1, closeCount.get());
            assertEquals(2, connectionCount.get());
            assertEquals(expectedIsolation, connection.getTransactionIsolation());
            try (ResultSet result = statement.executeQuery("SELECT 42")) {
               assertTrue(result.next());
               assertEquals(42, result.getInt(1));
            }
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_UNCOMMITTED);
         }

         try (Connection connection = ds.getConnection()) {
            assertEquals(expectedIsolation, connection.getTransactionIsolation());
         }
      }
   }

   @Test
   public void testReadOnly() throws Exception
   {
      try (HikariDataSource ds = newHikariDataSource()) {
         ds.setCatalog("test");
         ds.setMinimumIdle(1);
         ds.setMaximumPoolSize(1);
         ds.setConnectionTestQuery("VALUES 1");
         ds.setDataSourceClassName("com.zaxxer.hikari.mocks.StubDataSource");

         try (Connection connection = ds.getConnection()) {
            Connection unwrap = connection.unwrap(Connection.class);
            connection.setReadOnly(true);
            connection.close();

            assertFalse(unwrap.isReadOnly());
         }
      }
   }

   @Test
   public void testCatalog() throws SQLException
   {
      try (HikariDataSource ds = newHikariDataSource()) {
         ds.setCatalog("test");
         ds.setMinimumIdle(1);
         ds.setMaximumPoolSize(1);
         ds.setConnectionTestQuery("VALUES 1");
         ds.setDataSourceClassName("com.zaxxer.hikari.mocks.StubDataSource");

         try (Connection connection = ds.getConnection()) {
            Connection unwrap = connection.unwrap(Connection.class);
            connection.setCatalog("other");
            connection.close();

            assertEquals("test", unwrap.getCatalog());
         }
      }
   }

   @Test
   public void testCommitTracking() throws SQLException
   {
      try (HikariDataSource ds = newHikariDataSource()) {
         ds.setAutoCommit(false);
         ds.setMinimumIdle(1);
         ds.setMaximumPoolSize(1);
         ds.setConnectionTestQuery("VALUES 1");
         ds.setDataSourceClassName("com.zaxxer.hikari.mocks.StubDataSource");

         try (Connection connection = ds.getConnection()) {
            Statement statement = connection.createStatement();
            statement.execute("SELECT something");
            assertTrue(TestElf.getConnectionCommitDirtyState(connection));

            connection.commit();
            assertFalse(TestElf.getConnectionCommitDirtyState(connection));

            statement.execute("SELECT something", Statement.NO_GENERATED_KEYS);
            assertTrue(TestElf.getConnectionCommitDirtyState(connection));

            connection.rollback();
            assertFalse(TestElf.getConnectionCommitDirtyState(connection));

            ResultSet resultSet = statement.executeQuery("SELECT something");
            assertTrue(TestElf.getConnectionCommitDirtyState(connection));

            connection.rollback(null);
            assertTrue(TestElf.getConnectionCommitDirtyState(connection));

            resultSet.updateRow();
            assertTrue(TestElf.getConnectionCommitDirtyState(connection));

            connection.setReadOnly(!connection.isReadOnly());
            assertTrue(TestElf.getConnectionCommitDirtyState(connection));
         }
      }
   }
}
