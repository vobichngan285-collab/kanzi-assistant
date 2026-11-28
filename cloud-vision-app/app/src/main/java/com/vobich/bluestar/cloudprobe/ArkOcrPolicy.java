package com.vobich.bluestar.cloudprobe;
import java.net.URI;
import java.util.Locale;
/** Only the explicitly tested official Ark Seed 2.1 model IDs. */
final class ArkOcrPolicy {
    static boolean matches(String url,String model){
        if(url==null||model==null)return false;
        try{
            URI u=new URI(url.trim());
            String m=model.trim().toLowerCase(Locale.ROOT);
            return "https".equalsIgnoreCase(u.getScheme()) &&
                "ark.cn-beijing.volces.com".equalsIgnoreCase(u.getHost()) &&
                (u.getPort()==-1||u.getPort()==443) && u.getUserInfo()==null &&
                "/api/v3/chat/completions".equals(u.getPath()) &&
                u.getQuery()==null && u.getFragment()==null &&
                (m.equals("doubao-seed-2-1-pro-260915") ||
                 m.equals("doubao-seed-2-1-pro-260628") ||
                 m.equals("doubao-seed-2-1-turbo-260628") ||
                 m.equals("doubao-seed-2-1-lite-260915"));
        }catch(Exception ignored){return false;}
    }
    static String mode(String value){return "low".equals(value)||"high".equals(value)?value:"off";}
    static boolean enabled(String value){return !"off".equals(mode(value));}
    static int readTimeout(String value){return enabled(value)?120000:45000;}
    static int totalTimeout(String value){return enabled(value)?180000:60000;}
    static int totalBudget(int answer,String value){return answer+(enabled(value)?8192:0);}
    static String safe(String value,String key){
        String s=value==null?"":value;
        if(key!=null&&!key.trim().isEmpty())s=s.replace(key.trim(),"[REDACTED]");
        return s.replace('\r',' ').replace('\n',' ').substring(0,Math.min(s.replace('\r',' ').replace('\n',' ').length(),500));
    }
}
