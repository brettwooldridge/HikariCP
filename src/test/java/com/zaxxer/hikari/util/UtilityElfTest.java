/*
 * Copyright (C) 2013, 2019 Brett Wooldridge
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

package com.zaxxer.hikari.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class UtilityElfTest
{
   @Test
   public void shouldReturnValidTransactionIsolationLevel()
   {
      //Act
      int expectedLevel = UtilityElf.getTransactionIsolation("TRANSACTION_SQL_SERVER_SNAPSHOT_ISOLATION_LEVEL");

      //Assert
      assertEquals(4096, expectedLevel);
   }

   @Test(expected = IllegalArgumentException.class)
   public void shouldThrowWhenInvalidTransactionNameGiven()
   {
      //Act
      UtilityElf.getTransactionIsolation("INVALID_TRANSACTION");
   }

   @Test
   public void shouldReturnTransationIsolationLevelFromInteger()
   {
      int expectedLevel = UtilityElf.getTransactionIsolation("4096");
      assertEquals(4096, expectedLevel);
   }

   @Test(expected = IllegalArgumentException.class)
   public void shouldThrowWhenInvalidTransactionIntegerGiven()
   {
      //Act
      UtilityElf.getTransactionIsolation("9999");
   }

   @Test
   public void shouldCreateInstanceOfClassWithConstructorThatAcceptsSuperClassAndInterfaceAndClassOfArguments() {
      //Act
      UtilityElf.createInstance("com.zaxxer.hikari.util.UtilityElfTest$ClassZ",
         Object.class,
         new ClassB(),
         new ClassC(),
         new ClassD());
   }

   @Test
   public void shouldMaskAuthorityPassword()
   {
      assertEquals("jdbc:postgresql://admin:<masked>@db.internal:5432/prod",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:postgresql://admin:s3cret@db.internal:5432/prod"));
      assertEquals("jdbc:mysql://:<masked>@host/db",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:mysql://:secret@host/db"));
      assertEquals("jdbc:postgresql://app:<masked>@host/db",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:postgresql://app:123,sec;ret@host/db"));
   }

   @Test
   public void shouldMaskThroughLastAtSignBeforeQuery()
   {
      assertEquals("jdbc:mysql://app:<masked>@host:3306?user=admin@example.org&password=<masked>",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:mysql://app:p:a@ss@host:3306?user=admin@example.org&password=other"));
   }

   @Test
   public void shouldMaskPasswordThatLooksLikeAParameter()
   {
      assertEquals("jdbc:mysql://app:<masked>@host/db?password=<masked>",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:mysql://app:123;password=suffix@host/db?password=other"));
      assertEquals("jdbc:mysql://app:<masked>@host;password=<masked>",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:mysql://app:p@ss@host;password=other@ss"));
   }

   @Test
   public void shouldMaskPasswordsPerHost()
   {
      assertEquals("jdbc:mysql://alice:<masked>@one:3306,bob:<masked>@two:3307/db",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:mysql://alice:p@ss@one:3306,bob:secret@two:3307/db"));
      assertEquals("jdbc:mysql://alice@one,bob:<masked>@two/db",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:mysql://alice@one,bob:secret@two/db"));
      assertEquals("jdbc:mysql://[::1]:3306,one:3306,bob:<masked>@two/db",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:mysql://[::1]:3306,one:3306,bob:secret@two/db"));
   }

   @Test
   public void shouldPreserveHostAndParametersWithoutUserInfo()
   {
      assertEquals("jdbc:mysql://host:3306/db?password=<masked>&user=admin",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:mysql://host:3306/db?password=secret&user=admin"));
      assertEquals("jdbc:sqlserver://host:1433;user=admin@example.org;password=<masked>",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:sqlserver://host:1433;user=admin@example.org;password=p@ss"));
      assertEquals("jdbc:sqlserver://[::1]:1433;password=<masked>;applicationName=a/b",
         UtilityElf.maskPasswordInJdbcUrl("jdbc:sqlserver://[::1]:1433;password=p@ss;applicationName=a/b"));
   }

   @Test
   public void shouldIgnoreAtSignsOutsideTheAuthority()
   {
      assertUnchanged("jdbc:mysql://host:3306/db@name");
      assertUnchanged("jdbc:mysql://host:3306?user=admin@example.org");
      assertUnchanged("jdbc:mysql://host:3306#admin@example.org");
      assertUnchanged("jdbc:mysql://host:3306/db?label=a,b:80@domain");
   }

   private static void assertUnchanged(String url)
   {
      assertEquals(url, UtilityElf.maskPasswordInJdbcUrl(url));
   }

   public static class ClassA {}

   public static final class ClassB extends ClassA {}

   public interface InterfaceC {}

   public final static class ClassC implements InterfaceC {}

   public final static class ClassD {}

   public final static class ClassZ {
      public ClassZ(ClassA _superClassA, InterfaceC _interfaceC, ClassD _classD) {}
   }
}
