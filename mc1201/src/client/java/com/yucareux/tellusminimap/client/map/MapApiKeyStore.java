package com.yucareux.tellusminimap.client.map;

import com.yucareux.tellusminimap.client.security.CredentialStore;
import java.nio.file.Path;

/** @deprecated Use the unified {@link CredentialStore}; retained as a map UI compatibility facade. */
@Deprecated(forRemoval = false)
public final class MapApiKeyStore {
   private MapApiKeyStore() {}
   public static String resolve(String propertyName) { return CredentialStore.resolve(propertyName); }
   public static String localValue(String propertyName) { return CredentialStore.localValue(propertyName); }
   public static boolean systemOverride(String propertyName) { return CredentialStore.systemOverride(propertyName); }
   public static KeySource source(String propertyName) { return switch (CredentialStore.source(propertyName)) {
      case NONE -> KeySource.NONE;
      case LOCAL_CONFIG -> KeySource.LOCAL_CONFIG;
      case SYSTEM_PROPERTY -> KeySource.SYSTEM_PROPERTY;
   }; }
   public static void setLocal(String propertyName, String value) {
      try { CredentialStore.setLocal(propertyName, value); }
      catch (CredentialStore.PersistenceException failure) { throw new PersistenceException(failure.getMessage(), failure); }
   }
   public static void clearLocal(String propertyName) { setLocal(propertyName, ""); }
   public static Path path() { return CredentialStore.path(); }
   public static final class PersistenceException extends RuntimeException {
      public PersistenceException(String message, Throwable cause) { super(message, cause); }
   }
   public enum KeySource { NONE, LOCAL_CONFIG, SYSTEM_PROPERTY }
}
