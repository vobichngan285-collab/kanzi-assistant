package com.vobich.bluestar.cloudprobe;
public class ArkOcrPolicyTest {
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args){
 String url="https://ark.cn-beijing.volces.com/api/v3/chat/completions",model="doubao-seed-2-1-pro-260915";
 check(ArkOcrPolicy.matches(url,model));
 check(!ArkOcrPolicy.matches(url,"qwen3.8-flash"));
 check(!ArkOcrPolicy.matches("https://evil.example/api/v3/chat/completions",model));
 check(!ArkOcrPolicy.matches(url+"?key=x",model));
 check(!ArkOcrPolicy.matches(url.replace("https:","http:"),model));
 check(!ArkOcrPolicy.matches(url.replace(".com/",".com:444/"),model));
 check(!ArkOcrPolicy.enabled("off")&&!ArkOcrPolicy.enabled(null));
 check(ArkOcrPolicy.enabled("low")&&ArkOcrPolicy.enabled("high"));
 check(ArkOcrPolicy.totalBudget(3800,"off")==3800);
 check(ArkOcrPolicy.totalBudget(3800,"low")==11992);
 check(ArkOcrPolicy.safe("secret\nerror","secret").equals("[REDACTED] error"));
 System.out.println("PASS Ark vendor scope, budgets and redaction");
 }
}
