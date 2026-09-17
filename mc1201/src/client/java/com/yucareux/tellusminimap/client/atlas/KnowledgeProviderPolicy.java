package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.KnowledgePolicy;
import java.util.List;

/** TM52.2 provider preference policy. Place nationality never disables an encyclopedia source. */
final class KnowledgeProviderPolicy {
   enum Provider { REGIONAL_GATEWAY, GLOBAL_GATEWAY, BAIDU, WIKIMEDIA }
   private KnowledgeProviderPolicy() {}

   /**
    * The legacy mainlandChina parameter is retained for source/binary compatibility, but TM52.2
    * deliberately does not use it. Ordering is language/preference based and every enabled source
    * may serve any location when its identity checks pass.
    */
   static List<Provider> nearest(KnowledgePolicy policy, boolean mainlandChina, boolean chineseLanguage) {
      return plan(policy, chineseLanguage);
   }

   static List<Provider> byTitle(KnowledgePolicy policy, boolean mainlandChina, boolean chineseLanguage) {
      return plan(policy, chineseLanguage);
   }

   private static List<Provider> plan(KnowledgePolicy policy, boolean chineseLanguage) {
      KnowledgePolicy effective = policy == null ? KnowledgePolicy.SMART : policy;
      return switch (effective) {
         case SMART -> chineseLanguage
            ? List.of(Provider.WIKIMEDIA, Provider.BAIDU, Provider.GLOBAL_GATEWAY, Provider.REGIONAL_GATEWAY)
            : List.of(Provider.WIKIMEDIA, Provider.GLOBAL_GATEWAY, Provider.REGIONAL_GATEWAY, Provider.BAIDU);
         case LOW_LATENCY -> chineseLanguage
            ? List.of(Provider.BAIDU, Provider.WIKIMEDIA, Provider.GLOBAL_GATEWAY, Provider.REGIONAL_GATEWAY)
            : List.of(Provider.WIKIMEDIA, Provider.GLOBAL_GATEWAY, Provider.REGIONAL_GATEWAY, Provider.BAIDU);
         case LANGUAGE_FIRST -> chineseLanguage
            ? List.of(Provider.BAIDU, Provider.WIKIMEDIA, Provider.GLOBAL_GATEWAY, Provider.REGIONAL_GATEWAY)
            : List.of(Provider.WIKIMEDIA, Provider.GLOBAL_GATEWAY, Provider.REGIONAL_GATEWAY, Provider.BAIDU);
         case OPEN_DATA_FIRST -> List.of(Provider.WIKIMEDIA, Provider.GLOBAL_GATEWAY, Provider.REGIONAL_GATEWAY, Provider.BAIDU);
      };
   }
}
