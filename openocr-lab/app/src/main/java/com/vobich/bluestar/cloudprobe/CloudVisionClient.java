package com.vobich.bluestar.cloudprobe;

import android.os.SystemClock;
import android.net.Network;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Beijing DashScope-compatible single-image OCR / streaming vision (no key/image logging). */
public final class CloudVisionClient {
    private static final String ENDPOINT="https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions";
    interface PartListener { void onSpeakablePart(String part); }
    interface DiagnosticListener { void onEvent(String event); }
    private static final java.util.concurrent.ScheduledExecutorService ARK_WATCHDOG=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"ArkDeadline");t.setDaemon(true);return t;});
    private static void arkNote(Cancellation cancel,String event){android.util.Log.i("BlueStarArk",event);if(cancel!=null&&cancel.diagnostic!=null)try{cancel.diagnostic.onEvent(event);}catch(RuntimeException ignored){}}
    private static String textField(JSONObject o,String key){return o==null||o.isNull(key)?"":o.optString(key,"");}
    private static void arkUsage(Cancellation cancel,JSONObject usage){if(usage==null)return;JSONObject detail=usage.optJSONObject("completion_tokens_details");int completion=usage.optInt("completion_tokens",-1), reasoning=detail==null?-1:detail.optInt("reasoning_tokens",-1);arkNote(cancel,"ARK_USAGE prompt_tokens="+usage.optInt("prompt_tokens",-1)+" completion_tokens="+completion+" reasoning_tokens="+reasoning+" non_reasoning_completion_tokens="+(completion>=0&&reasoning>=0&&completion>=reasoning?completion-reasoning:-1)+" total_tokens="+usage.optInt("total_tokens",-1));}
    private static void arkFinish(String finish)throws Exception{if("length".equals(finish)||"content_filter".equals(finish)||"tool_calls".equals(finish))throw new Exception("豆包未完整返回正文: finish_reason="+finish);}
    private static String arkError(JSONObject error,String key){return ArkOcrPolicy.safe(error.optString("code","unknown")+" "+error.optString("message",""),key);}

    /** Per-photo cancellation: mark stale first, then disconnect its actual socket. */
    public static final class Cancellation {
        private volatile boolean cancelled;
        private volatile DiagnosticListener diagnostic;
        private volatile String arkMode="off";
        void configureArk(String mode,DiagnosticListener listener){arkMode=ArkOcrPolicy.mode(mode);diagnostic=listener;}
        void diagnostic(String event){if(diagnostic!=null)try{diagnostic.onEvent(event);}catch(RuntimeException ignored){}}
        private HttpURLConnection active;
        synchronized void attach(HttpURLConnection connection) throws InterruptedException {
            if(cancelled||Thread.currentThread().isInterrupted()){
                connection.disconnect();
                throw new InterruptedException("旧照片云端请求已取消");
            }
            active=connection;
        }
        synchronized void cancel(){
            cancelled=true;
            if(active!=null)active.disconnect();
        }
        synchronized void detach(HttpURLConnection connection){
            if(active==connection)active=null;
        }
        boolean isCancelled(){return cancelled;}
        void check() throws InterruptedException {
            if(cancelled||Thread.currentThread().isInterrupted())
                throw new InterruptedException("旧照片云端请求已取消");
        }
    }
    static final class Result {
        final String text, model, serverModel;
        final long networkMs, uploadMs, firstTextMs, firstSpeakableMs;
        final long firstLineReadyMs, responseHeadersMs;
        final int promptTokens, completionTokens;
        int requestBytes=-1;
        Result withRequestBytes(int bytes){requestBytes=bytes;return this;}
        Result(String text,String model,String serverModel,long networkMs,long uploadMs,
               long firstTextMs,long firstSpeakableMs,long firstLineReadyMs,
               long responseHeadersMs,int promptTokens,int completionTokens){
            this.text=text;this.model=model;this.serverModel=serverModel;this.networkMs=networkMs;
            this.uploadMs=uploadMs;
            this.firstTextMs=firstTextMs;this.firstSpeakableMs=firstSpeakableMs;
            this.firstLineReadyMs=firstLineReadyMs;this.responseHeadersMs=responseHeadersMs;
            this.promptTokens=promptTokens;this.completionTokens=completionTokens;
        }
    }

    static Result recognize(byte[] jpeg,String key,TaskCatalog.Task task,
                            String visionModel,PartListener listener) throws Exception {
        return recognizeInternal(jpeg,key,task,visionModel,listener,false,false,
            OcrSpeedExperiment.A,null);
    }

    /** One optional web-enabled recheck of an existing photographed image. */
    static Result recognize(byte[] jpeg,String key,TaskCatalog.Task task,
                            String visionModel,PartListener listener,
                            boolean allowSearch) throws Exception {
        return recognizeInternal(jpeg,key,task,visionModel,listener,false,allowSearch,
            OcrSpeedExperiment.A,null);
    }

    /** Exactly one image request, with OCR playback policy captured at tap time. */
    static Result recognize(byte[] jpeg,String key,TaskCatalog.Task task,
                            String model,PartListener listener,String ocrSpeedMode)
                            throws Exception {
        return recognizeInternal(jpeg,key,task,model,listener,false,false,
            OcrSpeedExperiment.normalize(ocrSpeedMode),null);
    }

    /** Route C110 photo cloud traffic explicitly over cellular, NEVER via camera Wi-Fi. */
    static Result recognize(byte[] jpeg,String key,TaskCatalog.Task task,
                            String model,PartListener listener,String ocrSpeedMode,
                            Network network) throws Exception {
        return recognizeInternal(jpeg,key,task,model,listener,false,false,
            OcrSpeedExperiment.normalize(ocrSpeedMode),network);
    }

    static Result recognize(byte[] jpeg,String key,TaskCatalog.Task task,
                            String model,PartListener listener,boolean allowSearch,
                            Network network) throws Exception {
        return recognizeInternal(jpeg,key,task,model,listener,false,allowSearch,
            OcrSpeedExperiment.A,network);
    }

    /** One text-only Chat Completions request; strictly NO JPEG/image_url. */
    static Result recognizeText(String textPrompt,String key,String model,
                               PartListener listener,boolean allowSearch) throws Exception {
        return recognizeText(textPrompt,key,model,listener,allowSearch,null);
    }

    static Result recognizeText(String textPrompt,String key,String model,
                               PartListener listener,boolean allowSearch,Network network)
                               throws Exception {
        if(textPrompt==null||textPrompt.trim().isEmpty())
            throw new IllegalArgumentException("文字智能分析缺少上下文");
        TaskCatalog.Task task=new TaskCatalog.Task(
            "text-followup","文字智能分析",textPrompt,TaskCatalog.VISION,true,"✦");
        return recognizeInternal(null,key,task,model,listener,true,allowSearch,
            OcrSpeedExperiment.A,network);
    }

    /** User-configured role routing. No caller reimplements the cloud protocol. */
    static Result recognize(byte[] jpeg,CloudProviderStore.Config cfg,TaskCatalog.Task task,
                            PartListener listener,String ocrSpeedMode,Network network)
                            throws Exception {
        return recognizeInternal(jpeg,cfg.key,task,cfg.model,listener,false,false,
            OcrSpeedExperiment.normalize(ocrSpeedMode),network,cfg);
    }
    /** Latest-photo capture can abandon ONLY its own HTTP connection. */
    static Result recognize(byte[] jpeg,CloudProviderStore.Config cfg,TaskCatalog.Task task,
                            PartListener listener,String ocrSpeedMode,Network network,
                            Cancellation cancel) throws Exception {
        return recognizeInternal(jpeg,cfg.key,task,cfg.model,listener,false,false,
            OcrSpeedExperiment.normalize(ocrSpeedMode),network,cfg,cancel);
    }
    static Result recognize(byte[] jpeg,CloudProviderStore.Config cfg,TaskCatalog.Task task,
                            PartListener listener,boolean allowSearch,Network network)
                            throws Exception {
        return recognizeInternal(jpeg,cfg.key,task,cfg.model,listener,false,allowSearch,
            OcrSpeedExperiment.A,network,cfg);
    }
    static Result recognizeText(String textPrompt,CloudProviderStore.Config cfg,
                                PartListener listener,boolean allowSearch,Network network)
                                throws Exception {
        if(textPrompt==null||textPrompt.trim().isEmpty())
            throw new IllegalArgumentException("文字智能分析缺少上下文");
        TaskCatalog.Task task=new TaskCatalog.Task(
            "text-followup","文字智能分析",textPrompt,TaskCatalog.VISION,true,"✦");
        return recognizeInternal(null,cfg.key,task,cfg.model,listener,true,allowSearch,
            OcrSpeedExperiment.A,network,cfg);
    }

    static Result organizeOcr(String prompt,CloudProviderStore.Config cfg,Network network,Cancellation cancel) throws Exception {
        return organizeOcr(prompt,cfg,network,cancel,null);
    }
    static Result organizeOcr(String prompt,CloudProviderStore.Config cfg,Network network,Cancellation cancel,PartListener listener) throws Exception {
        if(prompt==null||prompt.trim().isEmpty())throw new IllegalArgumentException("没有OCR文字");
        TaskCatalog.Task task=new TaskCatalog.Task("hybrid-order","端云文字整理",prompt,TaskCatalog.VISION,true,"▤");
        return recognizeInternal(null,cfg.key,task,cfg.model,listener,true,false,OcrSpeedExperiment.A,network,cfg,cancel);
    }

    private static Result recognizeInternal(byte[] jpeg,String key,TaskCatalog.Task task,
                               String visionModel,PartListener listener,
                               boolean textOnly,boolean allowSearch,String ocrSpeedMode,
                               Network cloudNetwork) throws Exception {
        return recognizeInternal(jpeg,key,task,visionModel,listener,textOnly,
            allowSearch,ocrSpeedMode,cloudNetwork,null);
    }

    private static Result recognizeInternal(byte[] jpeg,String key,TaskCatalog.Task task,
                               String visionModel,PartListener listener,
                               boolean textOnly,boolean allowSearch,String ocrSpeedMode,
                               Network cloudNetwork,CloudProviderStore.Config cfg) throws Exception {
        return recognizeInternal(jpeg,key,task,visionModel,listener,textOnly,
            allowSearch,ocrSpeedMode,cloudNetwork,cfg,null);
    }

    private static Result recognizeInternal(byte[] jpeg,String key,TaskCatalog.Task task,
                               String visionModel,PartListener listener,
                               boolean textOnly,boolean allowSearch,String ocrSpeedMode,
                               Network cloudNetwork,CloudProviderStore.Config cfg,
                               Cancellation cancel) throws Exception {
        if(cancel!=null)cancel.check();
        if(key==null||key.trim().isEmpty())
            throw new IllegalArgumentException("请先在设置中配置API Key");
        boolean isOcr=TaskCatalog.OCR.equals(task.engine);
        // Dedicated OCR protocol: no Chat messages, stream flag or choices[].
        // The same camera JPEG and cellular Network go straight to layout_parser.
        if(cfg!=null&&cfg.custom&&CloudProviderStore.LAYOUT.equals(cfg.protocol)){
            if(!isOcr||textOnly)
                throw new IllegalArgumentException("Layout Parsing 只能用于图片文字识别");
            return LayoutParsingClient.recognize(jpeg,cfg,cloudNetwork,cancel);
        }
        boolean isBook=isOcr&&ReadingRules.TASK_ID.equals(task.id);
        boolean connectionTest="model-probe".equals(task.id);
        boolean hybrid=textOnly&&"hybrid-order".equals(task.id);
        // Default Bailian behavior is intentionally byte-for-byte unchanged.
        // Other vendors start non-streaming unless the user explicitly enables SSE.
        boolean custom=cfg!=null&&cfg.custom;
        boolean officialZhipuChat=custom&&
            CloudProviderPolicy.zhipuFastVisualOcr(cfg.url,visionModel);
        // Trial only: leave reading pages, customized prompts and all non-GLM
        // providers on their already-verified path.
        boolean trialZhipuOcr=officialZhipuChat&&isOcr&&!textOnly&&
            !isBook&&"ocr".equals(task.id);
        boolean streaming=custom?(cfg.stream&&!connectionTest):
            ((!isOcr&&!connectionTest)||(isOcr&&OcrSpeedExperiment.streaming(ocrSpeedMode)));
        // Text recognition permits dedicated OCR plus the three visual models.
        // Other visual tasks retain their separate three-choice selector.
        if(!custom&&isOcr&&OcrModelCatalog.indexOf(visionModel)<0)
            throw new IllegalArgumentException("所选文字识别模型不支持，请重新选择");
        if(!custom&&!isOcr&&VisionModelCatalog.indexOf(visionModel)<0)
            throw new IllegalArgumentException("所选视觉模型不支持，请重新选择");
        String model=visionModel;
        boolean customPreset=!task.custom&&!task.instruction.equals(
            TaskCatalog.defaultInstruction(task.id));
        String instruction;
        if(textOnly){
            instruction=task.instruction;
        }else if(isOcr){
            // For the dedicated qwen-vl-ocr book task use its documented
            // text_recognition prompt, not the bounding-box localization prompt.
            // Other OCR model choices keep the existing concise text-first task.
            instruction=isBook&&OcrModelCatalog.DEDICATED.equals(model)?
                ReadingRules.DEDICATED_TEXT_PROMPT:task.instruction;
        }else if("menu".equals(task.id)){
            instruction="只根据照片可见信息完成用户当前任务："+task.instruction+
                "。不猜测看不清的信息，不使用Markdown格式。";
        }else if(task.custom||customPreset){
            instruction="只根据照片可见信息完成用户指令："+task.instruction+
                "。优先执行用户指令，不猜测看不清的内容，不使用Markdown格式。";
        }else{
            instruction="只根据照片中真实可见的信息完成任务："+task.instruction+
                "。用中文直接说最重要的信息，尽量控制在80字以内，最多3句。"+
                "不做冗长解释，不重复题目，不使用Markdown符号；文字和细节看不清就说明看不清。";
        }
        // Stock GLM photo OCR only: faster direct line-first output.
        // Users who edited the OCR instruction keep their exact own text.
        instruction=CloudProviderPolicy.fastZhipuOcrInstruction(
            instruction,officialZhipuChat,trialZhipuOcr&&!customPreset);
        // Only the standard "朗读文字" OCR job uses the user's explicitly
        // saved model-specific prompt. Other tasks/book pages are untouched.
        if(cfg!=null&&isOcr&&!textOnly&&"ocr".equals(task.id)&&
           cfg.ocrPrompt!=null&&!cfg.ocrPrompt.isEmpty())
            instruction=cfg.ocrPrompt;
        JSONArray content=new JSONArray()
            .put(new JSONObject().put("type","text").put("text",instruction));
        if(!textOnly){
            if(jpeg==null||jpeg.length==0)throw new IllegalArgumentException("没有可用的照片");
            JSONObject image=new JSONObject().put("type","image_url").put("image_url",
                new JSONObject().put("url","data:image/jpeg;base64,"+
                    Base64.encodeToString(jpeg,Base64.NO_WRAP)));
            content.put(image);
        }
        // Fast Max follows the same concise token ceilings as Flash.
        boolean fastMax=VisionModelCatalog.isEmergencyMax(model);
        int maxOutput=hybrid?3800:isOcr?(isBook?3800:1200):(connectionTest?64:
            (textOnly?550:("menu".equals(task.id)?550:((task.custom||customPreset)?650:350))));
        boolean ark=custom&&ArkOcrPolicy.matches(cfg.url,model);
        String arkMode=ark&&cancel!=null&&!connectionTest?cancel.arkMode:"off";
        JSONObject body=new JSONObject().put("model",model).put("stream",streaming)
            .put("max_tokens",maxOutput).put("messages",new JSONArray().put(
                new JSONObject().put("role","user").put("content",content)));
        // Only allow-listed official vendor APIs receive reasoning parameters.
        // Each model has its own persisted switch; default remains OFF.
        if(cfg!=null&&CloudThinkingPolicy.QWEN.equals(cfg.thinkingStyle))
            body.put("enable_thinking",!hybrid&&cfg.thinking);
        else if(cfg!=null&&CloudThinkingPolicy.ZHIPU.equals(cfg.thinkingStyle))
            body.put("thinking",new JSONObject().put("type",
                !hybrid&&cfg.thinking?"enabled":"disabled"));
        else if(!custom&&(VisionModelCatalog.isBudgetFlash(model)||fastMax))
            body.put("enable_thinking",false);
        // For unknown/unsupported vendors: NO guessed thinking parameters.
        // SSE reads only delta.content; reasoning_content is never sent to TTS.
        // Official Bailian Chat Completions: enable_search on the SAME request.
        // Only explicit follow-ups qualify. This never forces a paid search,
        // never creates an extra HTTP request, and never searches OCR photos.
        boolean web=!custom&&SearchRoutePolicy.allow(task.id,task.engine,model,allowSearch);
        if(web)body.put("enable_search",true);
        if(ark){
            body.put("thinking",new JSONObject().put("type",ArkOcrPolicy.enabled(arkMode)?"enabled":"disabled"));
            if(ArkOcrPolicy.enabled(arkMode))body.put("reasoning_effort",arkMode);
            body.remove("max_tokens"); // Ark forbids both length parameters in the same request.
            body.put("max_completion_tokens",ArkOcrPolicy.totalBudget(maxOutput,arkMode));
        }
        if(streaming&&(!custom||ark))
            body.put("stream_options",new JSONObject().put("include_usage",true));

        URL endpoint=new URL(custom?CloudProviderPolicy.validatedUrl(cfg.url):ENDPOINT);
        HttpURLConnection connection=(HttpURLConnection)(cloudNetwork==null?
            endpoint.openConnection():cloudNetwork.openConnection(endpoint));
        connection.setRequestMethod("POST");
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(ark?ArkOcrPolicy.readTimeout(arkMode):(web?90000:45000));
        connection.setDoOutput(true);
        connection.setRequestProperty("Authorization","Bearer "+key.trim());
        connection.setRequestProperty("Content-Type","application/json");
        if(cancel!=null)cancel.attach(connection);
        long started=SystemClock.elapsedRealtime();
        // A fully read, successfully validated Zhipu OCR response may reuse
        // Java's standard HTTPS keep-alive connection on the next capture.
        // Errors, interruptions and other vendors still disconnect explicitly.
        boolean keepAliveEligible=false;
        java.util.concurrent.atomic.AtomicBoolean arkExpired=new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.ScheduledFuture<?> arkDeadline=ark?ARK_WATCHDOG.schedule(()->{arkExpired.set(true);arkNote(cancel,"ARK_DEADLINE total_ms="+ArkOcrPolicy.totalTimeout(arkMode));connection.disconnect();},ArkOcrPolicy.totalTimeout(arkMode),java.util.concurrent.TimeUnit.MILLISECONDS):null;
        try{
            byte[] request=body.toString().getBytes(StandardCharsets.UTF_8);
            if(ark)arkNote(cancel,"ARK_REQUEST model="+model+" stream="+streaming+" thinking="+arkMode+" base_budget="+maxOutput+" total_limit="+ArkOcrPolicy.totalBudget(maxOutput,arkMode)+" request_bytes="+request.length+" image_sent="+(textOnly?0:1));
            // Images are large: avoid HttpURLConnection's extra full-body buffer.
            // Text-only followups retain their existing transport behavior.
            if(!textOnly||hybrid)connection.setFixedLengthStreamingMode(request.length);
            try(OutputStream out=connection.getOutputStream()){out.write(request);}
            if(cancel!=null)cancel.check();
            // Includes connection establishment and request-body upload, not model execution.
            long uploadMs=SystemClock.elapsedRealtime()-started;
            if(ark)arkNote(cancel,"ARK_UPLOAD_DONE elapsed_ms="+uploadMs);
            int status=connection.getResponseCode();
            long headersMs=SystemClock.elapsedRealtime()-started;
            if(ark)arkNote(cancel,"ARK_HEADERS status="+status+" elapsed_ms="+headersMs+" content_type="+ArkOcrPolicy.safe(connection.getContentType(),key)+" request_id="+ArkOcrPolicy.safe(connection.getHeaderField("X-Request-Id"),key));
            if(status<200||status>=300){
                String error=readLimited(connection.getErrorStream());
                String reason="请求失败";
                try{
                    JSONObject detail=new JSONObject(error);
                    reason=detail.optString("code",detail.optString("message","云端请求失败"));
                    if(detail.has("error")){
                        JSONObject obj=detail.optJSONObject("error");
                        if(obj!=null)reason=obj.optString("code",obj.optString("message",reason));
                    }
                }catch(Exception ignored){}
                if(ark){try{JSONObject er=new JSONObject(error);JSONObject nested=er.optJSONObject("error");reason=arkError(nested==null?er:nested,key);}catch(Exception ignored){} arkNote(cancel,"ARK_HTTP_ERROR status="+status+" detail="+ArkOcrPolicy.safe(reason,key));}
                throw new Exception("云端HTTP "+status+"："+reason);
            }
            if(!streaming){
                JSONObject response=new JSONObject(readLimited(connection.getInputStream()));
                if(cancel!=null)cancel.check();
                if(ark){JSONObject error=response.optJSONObject("error");if(error!=null)throw new Exception("豆包API: "+arkError(error,key));arkUsage(cancel,response.optJSONObject("usage"));}
                JSONArray choices=response.optJSONArray("choices");
                if(choices==null||choices.length()==0)throw new Exception("云端没有返回识别内容");
                JSONObject choice0=choices.getJSONObject(0);
                JSONObject message=choice0.getJSONObject("message");
                String answer=ark?textField(message,"content"):message.optString("content","");
                if(ark){String finish=textField(choice0,"finish_reason");arkNote(cancel,"ARK_NONSTREAM_RESULT elapsed_ms="+(SystemClock.elapsedRealtime()-started)+" finish_reason="+finish+" server_model="+response.optString("model","")+" reasoning_summary_chars="+textField(message,"reasoning_content").length()+" content_chars="+answer.length());arkFinish(finish);}
                // Empty success is not a server/transport failure: notify via voice, no modal.
                JSONObject usage=response.optJSONObject("usage");
                int prompt=usage==null?-1:usage.optInt("prompt_tokens",-1);
                int completion=usage==null?-1:usage.optInt("completion_tokens",-1);
                String readable;
                if(isOcr){
                    try{readable=OcrResponseGate.requireReadable(answer);}
                    catch(OcrResponseGate.NoReadableTextException empty){
                        throw new OcrResponseGate.NoReadableTextException(
                            response.optString("model",""),prompt,completion);
                    }
                }else{
                    readable=answer==null?"":answer.trim();
                    if(readable.isEmpty())throw new Exception("模型连接测试没有返回文字");
                }
                keepAliveEligible=trialZhipuOcr;
                return new Result(readable,model,response.optString("model",""),
                    SystemClock.elapsedRealtime()-started,
                    uploadMs,-1,-1,-1,headersMs,
                    usage==null?-1:usage.optInt("prompt_tokens",-1),
                    usage==null?-1:usage.optInt("completion_tokens",-1)).withRequestBytes(request.length);
            }

            StringBuilder all=new StringBuilder();
            SpeechChunker speechChunks=new SpeechChunker();
            OcrLineChunks ocrLines=isOcr?new OcrLineChunks():null;
            long firstText=-1;
            String serverModel="";
            final long[] firstSpeakable={-1};
            final long[] firstLineReady={-1};
            java.util.function.Consumer<String> speakPart=part->{
                if(firstSpeakable[0]<0)
                    firstSpeakable[0]=SystemClock.elapsedRealtime()-started;
                if(listener!=null&&(cancel==null||!cancel.isCancelled()))listener.onSpeakablePart(part);
            };
            // B tracks first completed line without speaking. C delivers each
            // completed line once. An unbroken text is held until the end.
            java.util.function.Consumer<String> ocrLine=line->{
                if(firstLineReady[0]<0)
                    firstLineReady[0]=SystemClock.elapsedRealtime()-started;
                if(OcrSpeedExperiment.earlySpeak(ocrSpeedMode))
                    speakPart.accept(line);
            };
            int promptTokens=-1,completionTokens=-1;
            boolean outputTruncated=false;
            long arkFirstPacket=-1,arkFirstReason=-1,arkLastProgress=0;
            int arkChunks=0,arkReasonChars=0;
            String arkFinishReason="";boolean arkDone=false;
            try(BufferedReader reader=new BufferedReader(
                    new InputStreamReader(connection.getInputStream(),StandardCharsets.UTF_8))){
                String line;
                int charBudget=0;
                while((line=reader.readLine())!=null){
                    if(cancel!=null)cancel.check();
                    else if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    if(!line.startsWith("data:"))continue;
                    String payload=line.substring(5).trim();
                    if("[DONE]".equals(payload)){arkDone=true;break;}
                    if(payload.isEmpty())continue;
                    JSONObject chunk=new JSONObject(payload);
                    if(ark){arkChunks++;long elapsed=SystemClock.elapsedRealtime()-started;if(arkFirstPacket<0){arkFirstPacket=elapsed;arkNote(cancel,"ARK_FIRST_PACKET elapsed_ms="+elapsed);}JSONObject error=chunk.optJSONObject("error");if(error!=null)throw new Exception("豆包SSE: "+arkError(error,key));}
                    if(serverModel.isEmpty())
                        serverModel=chunk.optString("model","");
                    JSONObject usage=chunk.optJSONObject("usage");
                    if(usage!=null){
                        if(ark)arkUsage(cancel,usage);
                        promptTokens=usage.optInt("prompt_tokens",promptTokens);
                        completionTokens=usage.optInt("completion_tokens",completionTokens);
                    }
                    JSONArray choices=chunk.optJSONArray("choices");
                    if(choices==null||choices.length()==0)continue;
                    JSONObject choice=choices.getJSONObject(0);
                    if(isBook&&ReadingRules.truncated(choice.optString("finish_reason","")))
                        outputTruncated=true;
                    JSONObject delta=choice.optJSONObject("delta");
                    String part=ark?textField(delta,"content"):(delta==null?"":delta.optString("content",""));
                    if(ark){long elapsed=SystemClock.elapsedRealtime()-started;String f=textField(choice,"finish_reason");if(!f.isEmpty())arkFinishReason=f;String reasoning=textField(delta,"reasoning_content");arkReasonChars+=reasoning.length();if(!reasoning.isEmpty()&&arkFirstReason<0){arkFirstReason=elapsed;arkNote(cancel,"ARK_FIRST_REASONING_SUMMARY elapsed_ms="+elapsed);}if(elapsed-arkLastProgress>=5000){arkLastProgress=elapsed;arkNote(cancel,"ARK_PROGRESS elapsed_ms="+elapsed+" packets="+arkChunks+" reasoning_summary_chars="+arkReasonChars+" content_chars="+all.length());}}
                    if(part.isEmpty())continue;
                    if(firstText<0){firstText=SystemClock.elapsedRealtime()-started;if(ark)arkNote(cancel,"ARK_FIRST_CONTENT elapsed_ms="+firstText);}
                    charBudget+=part.length();
                    if(charBudget>(isBook?ReadingRules.MAX_PAGE_CHARS:6000))
                        throw new Exception("云端响应超过安全长度");
                    all.append(part);
                    if(isOcr)ocrLines.append(part,ocrLine);
                    else speechChunks.append(part,speakPart);
                }
            }
            if(cancel!=null)cancel.check();
            String answer=all.toString().trim();
            if(ark){arkNote(cancel,"ARK_STREAM_END done="+arkDone+" packets="+arkChunks+" finish_reason="+arkFinishReason+" server_model="+serverModel+" reasoning_summary_chars="+arkReasonChars+" content_chars="+answer.length()+" first_packet_ms="+arkFirstPacket+" first_reasoning_summary_ms="+arkFirstReason+" first_content_ms="+firstText);arkFinish(arkFinishReason);if(!arkDone&&!"stop".equals(arkFinishReason))throw new Exception("豆包流式响应未正常结束");}
            if(isBook&&outputTruncated)
                throw new Exception("书页输出达到模型长度限制，文字可能不完整，本页未保存");
            if(isBook&&!ReadingRules.usable(answer))
                throw new Exception("书页识别结果为空或超过本机安全长度，本页未保存");
            if(isBook&&ReadingRules.coordinatesOnly(answer))
                throw new Exception("OCR返回了文字定位坐标而不是书页原文，请检查模型和拍摄画面，本页未保存");
            // Validate completed OCR before queuing the final incomplete line.
            if(isOcr)answer=OcrResponseGate.requireReadable(answer);
            else if(answer.isEmpty())throw new Exception("云端没有返回有效内容");
            if(isOcr)ocrLines.finish(ocrLine);
            else speechChunks.finish(speakPart);
            keepAliveEligible=trialZhipuOcr;
            return new Result(answer,model,serverModel,SystemClock.elapsedRealtime()-started,
                uploadMs,firstText,firstSpeakable[0],firstLineReady[0],headersMs,
                promptTokens,completionTokens).withRequestBytes(request.length);
        }catch(Exception ex){
            if(ark){String detail=ArkOcrPolicy.safe(ex.getMessage(),key);arkNote(cancel,"ARK_ERROR elapsed_ms="+(SystemClock.elapsedRealtime()-started)+" kind="+ex.getClass().getSimpleName()+" detail="+detail);if(arkExpired.get())throw new Exception("豆包请求达到总超时限制",ex);throw new Exception("豆包请求失败: "+ex.getClass().getSimpleName()+" "+detail,ex);}
            throw ex;
        }finally{
            if(arkDeadline!=null)arkDeadline.cancel(false);
            if(cancel!=null)cancel.detach(connection);
            if(!keepAliveEligible||(cancel!=null&&cancel.isCancelled()))connection.disconnect();
        }
    }

    private static String readLimited(InputStream stream) throws Exception {
        if(stream==null)return "";
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(InputStream in=stream){
            byte[] buf=new byte[4096];int n;
            while((n=in.read(buf))!=-1){
                if(bytes.size()+n>1024*1024)throw new Exception("云端响应过大");
                bytes.write(buf,0,n);
            }
        }
        return bytes.toString("UTF-8");
    }
}
