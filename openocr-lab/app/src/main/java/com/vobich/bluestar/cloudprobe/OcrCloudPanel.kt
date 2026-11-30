package com.vobich.bluestar.cloudprobe
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.*

/** Original BlueStar provider, encrypted key storage and Chat/SSE client.
 * This bridge accepts only completed local OCR text. */
object OcrCloudPanel {
 private const val PREF="ocr_cloud_panel"
 private const val TASK="请按正常阅读顺序整理以下文字，参考空格和换行保留对应关系，不增删内容，不修改数字、价格和单位。直接输出朗读正文。"
 private fun prefs(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
 fun enabled(c:Context)=prefs(c).getBoolean("enabled",true)
 fun setEnabled(c:Context,v:Boolean){prefs(c).edit().putBoolean("enabled",v).apply()}
 private fun active(c:Context)=CloudProviderStore.selectedId(c,CloudProviderStore.VISION)
 private fun preset(c:Context)=if(prefs(c).getString("preset",VisionModelCatalog.FLASH_38)==VisionModelCatalog.FLASH_37)VisionModelCatalog.FLASH_37 else VisionModelCatalog.FLASH_38
 fun description(c:Context)=CloudProviderStore.activeModelDescription(c,CloudProviderStore.VISION,preset(c))
 fun show(a:Activity,changed:()->Unit){
  val box=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(24,12,24,12)}
  val scroll=ScrollView(a).apply{addView(box)}
  var d:AlertDialog?=null
  fun label(s:String){box.addView(TextView(a).apply{text=s;textSize=16f})}
  fun button(s:String,f:()->Unit){box.addView(Button(a).apply{text=s;setOnClickListener{f()}})}
  fun refresh(){d?.dismiss();changed();show(a,changed)}
  label("当前服务："+description(a))
  label("仅上传本地识别文字（含空格和换行），不上传图片或坐标。默认百炼 3.8 Flash，关闭思考。")
  for(model in listOf(VisionModelCatalog.FLASH_37,VisionModelCatalog.FLASH_38)){
   button((if(active(a).isEmpty()&&preset(a)==model)"当前 · " else "选择 · ")+model){
    prefs(a).edit().putString("preset",model).apply();CloudProviderStore.select(a,CloudProviderStore.VISION,"");refresh()
   }
  }
  button("配置百炼 API Key（两个预设共用）"){
   val key=EditText(a).apply{inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD;hint="粘贴百炼 API Key";setSingleLine(true)}
   val kd=AlertDialog.Builder(a).setTitle("百炼 API Key").setView(key).setNegativeButton("取消",null).setPositiveButton("保存",null).create()
   kd.setOnShowListener{kd.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
    try{val value=key.text.toString().trim();require(value.isNotEmpty()){"请输入 API Key"};CloudKeyStore.save(a,value);key.text.clear();kd.dismiss();refresh()}
    catch(t:Exception){Toast.makeText(a,"密钥保存失败",Toast.LENGTH_LONG).show()}
   }};kd.show()
  }
  for(profile in CloudProviderStore.list(a).filter{it.protocol==CloudProviderStore.CHAT}){
   button((if(profile.id==active(a))"当前 · " else "选择 · ")+profile.name+" · "+profile.model){CloudProviderStore.select(a,CloudProviderStore.VISION,profile.id);refresh()}
   button("编辑 · "+profile.name){d?.dismiss();edit(a,profile,null){changed();show(a,changed)}}
   button("删除 · "+profile.name){AlertDialog.Builder(a).setMessage("删除此配置及本机密钥？").setNegativeButton("取消",null).setPositiveButton("删除"){_,_->CloudProviderStore.delete(a,profile.id);refresh()}.show()}
  }
  button("添加千问 / 百炼"){d?.dismiss();edit(a,null,"qwen"){changed();show(a,changed)}}
  button("添加豆包 / 火山方舟"){d?.dismiss();edit(a,null,"ark"){changed();show(a,changed)}}
  button("添加其他兼容服务"){d?.dismiss();edit(a,null,null){changed();show(a,changed)}}
  label("云端AI任务")
  val prompt=EditText(a).apply{inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE;setText(prefs(a).getString("task",TASK));minLines=3}
  box.addView(prompt);button("恢复默认任务"){prompt.setText(TASK)}
  d=AlertDialog.Builder(a).setTitle("云端 AI / 服务器管理").setView(scroll).setNegativeButton("关闭",null).setPositiveButton("保存任务"){_,_->prefs(a).edit().putString("task",prompt.text.toString().trim().take(2000).ifBlank{TASK}).apply();changed()}.create()
  d?.show()
 }
 private fun edit(a:Activity,old:CloudProviderStore.Profile?,preset:String?,done:()->Unit){
  val box=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(24,8,24,8)}
  val scroll=ScrollView(a).apply{addView(box)}
  fun field(label:String,value:String,hintText:String,type:Int=InputType.TYPE_CLASS_TEXT):EditText{
   box.addView(TextView(a).apply{text=label})
   return EditText(a).apply{hint=hintText;inputType=type;setSingleLine(true);setText(value);box.addView(this)}
  }
  val name=field("配置名称",old?.name?:when(preset){"qwen"->"千问";"ark"->"豆包";else->""},"自定义名称")
  val url=field("完整 HTTPS API 地址",old?.url?:when(preset){"qwen"->CloudProviderStore.BAILIAN_URL;"ark"->"https://ark.cn-beijing.volces.com/api/v3/chat/completions";else->""},"https://…/chat/completions")
  val model=field("模型 ID",old?.model?:"","请填写厂商控制台模型 ID")
  val key=field("API Key（本机加密）","",if(old==null)"请粘贴自己的 API Key" else "留空保留原密钥",InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
  val stream=CheckBox(a).apply{text="启用流式响应";isChecked=old?.stream?:true;box.addView(this)}
  val d=AlertDialog.Builder(a).setTitle("编辑云端接口").setView(scroll).setNegativeButton("返回"){_,_->done()}.setPositiveButton("保存",null).create()
  d.setOnShowListener{d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
   try{
    val endpoint=CloudProviderPolicy.validatedUrl(url.text.toString())
    val secret=key.text.toString()
    if(old==null)require(secret.isNotBlank()){"请填写 API Key"}
    if(old!=null&&!ProviderKeyReusePolicy.sameProvider(old.url,endpoint))require(secret.isNotBlank()){"更换服务商须重新填写 API Key"}
    val profile=CloudProviderStore.save(a,CloudProviderStore.Profile(old?.id?:"",name.text.toString(),endpoint,model.text.toString(),CloudProviderStore.CHAT,stream.isChecked),secret)
    CloudProviderStore.select(a,CloudProviderStore.VISION,profile.id);key.text.clear();d.dismiss();done()
   }catch(t:Exception){Toast.makeText(a,t.message?:"保存失败",Toast.LENGTH_LONG).show()}
  }};d.show()
 }
 class Request {
  private val cancel=CloudVisionClient.Cancellation()
  fun cancel(){cancel.cancel()}
  fun run(c:Context,text:String,onPart:(String)->Unit):Result{
   require(text.isNotBlank()){"没有可上传的本地文字"}
   val id=active(c)
   val cfg=CloudProviderStore.resolveFor(c,CloudProviderStore.VISION,id,preset(c))
   val instruction=prefs(c).getString("task",TASK).orEmpty().ifBlank{TASK}
   cancel.configureArk("off",null)
   try{
    val r=CloudVisionClient.organizeOcr(instruction+"\n\n"+text,cfg,null,cancel){part->onPart(part)}
    return Result(r.text,r.model,r.requestBytes,r.promptTokens,r.completionTokens,r.networkMs,r.firstTextMs,r.firstSpeakableMs)
   }catch(t:Exception){throw IllegalStateException(ArkOcrPolicy.safe(t.message,cfg.key))}
  }
 }
 data class Result(val text:String,val model:String,val bytes:Int,val inputTokens:Int,val outputTokens:Int,val networkMs:Long,val firstTextMs:Long,val firstSpeakableMs:Long)
}
