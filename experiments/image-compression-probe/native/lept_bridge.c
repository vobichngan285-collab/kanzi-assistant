#include <jni.h>
#include <stdint.h>
#include "allheaders.h"
static void fail(JNIEnv* e,const char* s){jclass c=(*e)->FindClass(e,"java/lang/IllegalStateException");if(c)(*e)->ThrowNew(e,c,s);}
JNIEXPORT jbyteArray JNICALL Java_com_vobich_bluestar_cloudprobe_ImageAlgorithms_lept(JNIEnv* e,jclass klass,jbyteArray input,jint w,jint h,jint mode){
 if(w<1||h<1||(int64_t)w*h>40000000||(*e)->GetArrayLength(e,input)!=(int64_t)w*h){fail(e,"invalid gray dimensions");return NULL;}
 PIX* p=pixCreate(w,h,8);PIX* q=NULL;PIX* tmp=NULL;jbyteArray output=NULL;
 if(!p){fail(e,"pixCreate failed");return NULL;}
 jbyte* in=(*e)->GetByteArrayElements(e,input,NULL);if(!in)goto done;
 l_uint32* data=pixGetData(p);int stride=pixGetWpl(p);
 for(int y=0;y<h;y++){l_uint32* line=data+y*stride;for(int x=0;x<w;x++)SET_DATA_BYTE(line,x,(uint8_t)in[y*w+x]);}
 (*e)->ReleaseByteArrayElements(e,input,in,JNI_ABORT);
 if(mode==0)q=pixBackgroundNormSimple(p,NULL,NULL);
 else if(mode==1){if(pixOtsuAdaptiveThreshold(p,128,128,1,1,0.1f,NULL,&q)!=0)q=NULL;}
 else if(mode==2){if(pixSauvolaBinarizeTiled(p,15,0.34f,4,4,NULL,&q)!=0)q=NULL;}
 else if(mode==3){tmp=pixBackgroundNormSimple(p,NULL,NULL);if(tmp&&pixOtsuAdaptiveThreshold(tmp,128,128,1,1,0.1f,NULL,&q)!=0)q=NULL;}
 if(!q){fail(e,"Leptonica processing failed");goto done;}
 int depth=pixGetDepth(q);if(pixGetWidth(q)!=w||pixGetHeight(q)!=h||(depth!=1&&depth!=8)){fail(e,"unexpected Leptonica output");goto done;}
 output=(*e)->NewByteArray(e,w*h);if(!output)goto done;
 jbyte* out=(*e)->GetByteArrayElements(e,output,NULL);if(!out){output=NULL;goto done;}
 data=pixGetData(q);stride=pixGetWpl(q);
 for(int y=0;y<h;y++){l_uint32* line=data+y*stride;for(int x=0;x<w;x++)out[y*w+x]=(jbyte)(depth==1?(GET_DATA_BIT(line,x)?0:255):GET_DATA_BYTE(line,x));}
 (*e)->ReleaseByteArrayElements(e,output,out,0);
 done:pixDestroy(&tmp);pixDestroy(&q);pixDestroy(&p);return output;
}
