package com.vobich.bluestar.vivoprobe;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Reads only declaration tables for six already identified request/response types.
 * No class loading, bytecode bodies, transaction constants, assets or data directories. */
final class DexDeclarations {
    static final String[] TARGETS={
        "Lcom/vivo/aiservice/jovikit/cv/ICVRequest;",
        "Lcom/vivo/aiservice/jovikit/nlp/INLPRequest;",
        "Lcom/vivo/aiservice/jovikit/cv/VisionInfo;",
        "Lcom/vivo/aiservice/jovikit/nlp/NlpInfo;",
        "Lcom/vivo/aiservice/jovikit/cv/ICVResponse;",
        "Lcom/vivo/aiservice/jovikit/nlp/INLPResponse;"
    };
    static final int MAX_DEX=64*1024*1024;
    static String inspect(List<String> paths){
        StringBuilder out=new StringBuilder("DECLARATIONS_ONLY; NO_CODE_BODIES; NO_MODEL_CALL; NO_NETWORK\n");
        Set<String> found=new LinkedHashSet<>();
        int archive=0,entries=0,errors=0;long bytes=0;
        for(String path:new LinkedHashSet<>(paths)){
            if(Thread.currentThread().isInterrupted())break;
            if(archive>=12)break;
            archive++;
            try(ZipFile z=new ZipFile(path)){
                Enumeration<? extends ZipEntry> en=z.entries();
                while(en.hasMoreElements()){
                    if(Thread.currentThread().isInterrupted())break;
                    ZipEntry e=en.nextElement();
                    if(!e.getName().matches("classes([0-9]+)?\\.dex"))continue;
                    if(++entries>32){out.append("DEX_COUNT_LIMIT\n");break;}
                    long n=e.getSize();
                    if(n<112||n>MAX_DEX||bytes+n>192L*1024*1024){out.append("DEX_SIZE_LIMIT archive=").append(archive).append("\n");continue;}
                    bytes+=n;
                    try(InputStream in=z.getInputStream(e)){
                        byte[] data=new byte[(int)n];int pos=0;
                        while(pos<data.length){int k=in.read(data,pos,data.length-pos);if(k<=0)throw new IOException("short");pos+=k;}
                        if(in.read()!=-1)throw new IOException("size mismatch");
                        parse(data,out,found);
                    }catch(Exception ex){errors++;out.append("DEX_READ_ERROR ").append(ex.getClass().getSimpleName()).append("\n");}
                }
            }catch(Exception ex){errors++;out.append("ARCHIVE_ACCESS_ERROR ").append(ex.getClass().getSimpleName()).append("\n");}
        }
        for(String target:TARGETS)if(!found.contains(target))out.append("NOT_FOUND ").append(target).append("\n");
        return out.append("ARCHIVES=").append(archive).append(" DEX_ENTRIES=").append(entries).append(" FOUND=").append(found.size()).append(" ERRORS=").append(errors)
            .append("\nNOTE: declaration metadata only; neither SDK authorization nor model capability is proven.\n").toString();
    }
    static void parse(byte[] data,StringBuilder out,Set<String> found) throws IOException{
        D d=new D(data);
        for(int i=0;i<d.classes;i++){
            int off=d.classOff+32*i;
            String name=d.type(d.u32(off));
            if(!Arrays.asList(TARGETS).contains(name))continue;
            int flags=d.u32(off+4);
            boolean payload=name.endsWith("/VisionInfo;")||name.endsWith("/NlpInfo;");
            boolean isInterface=(flags&0x200)!=0;
            if(isInterface==payload){out.append("UNEXPECTED_TYPE_KIND ").append(name).append("\n");continue;}
            if(found.contains(name))continue;
            StringBuilder block=new StringBuilder(isInterface?"INTERFACE ":"DATA_CLASS ").append(name)
                .append(" access=0x").append(Integer.toHexString(flags)).append("\n");
            int interfaces=d.u32(off+12);
            if(interfaces!=0){
                int n=d.u32(interfaces);
                if(n>128)throw new IOException("interface count");
                d.range(interfaces+4,n*2);
                for(int k=0;k<n;k++)block.append(" IMPLEMENTS ").append(d.type(d.u16(interfaces+4+k*2))).append("\n");
            }
            int cd=d.u32(off+24);
            if(cd!=0){
                int[] p={cd};
                int sf=d.uleb(p),inf=d.uleb(p),direct=d.uleb(p),virtual=d.uleb(p);
                if((long)sf+inf+direct+virtual>20000)throw new IOException("class count");
                // Encoded field lists each restart the delta index. Only names/types/flags;
                // no static values, annotations, transaction identifiers or implementation.
                for(int count:new int[]{sf,inf}){
                    int id=0;
                    for(int k=0;k<count;k++){
                        int delta=d.uleb(p);
                        if(delta>d.fields-id)throw new IOException("field index");
                        id+=delta;
                        int access=d.uleb(p);
                        if(payload&&(access&0x1000)==0 && ((access&8)==0 || (access&1)!=0))
                            block.append(" FIELD ").append(d.fieldSignature(id))
                                .append(" access=0x").append(Integer.toHexString(access)).append("\n");
                    }
                }
                for(int count:new int[]{direct,virtual}){
                    int id=0;
                    for(int k=0;k<count;k++){
                        int delta=d.uleb(p);
                        if(delta>d.methods-id)throw new IOException("method index");
                        id+=delta;
                        int access=d.uleb(p);d.uleb(p); // Skip code offset; never read implementation.
                        if((access&1)!=0)block.append(" METHOD ").append(d.signature(id)).append("\n");
                    }
                }
            }
            found.add(name);out.append(block);
        }
    }
    private static final class D {
        final byte[] b;
        final int strings,stringOff,types,typeOff,protos,protoOff,fields,fieldOff,methods,methodOff,classes,classOff;
        D(byte[] b)throws IOException{
            this.b=b;
            if(b.length<112||b[0]!='d'||b[1]!='e'||b[2]!='x'||b[3]!=10||b[7]!=0)throw new IOException("magic");
            String v=new String(b,4,3,StandardCharsets.US_ASCII);
            if(!Arrays.asList("035","037","038","039","040").contains(v))throw new IOException("unsupported DEX version");
            if(u32(32)!=b.length||u32(36)!=112||u32(40)!=0x12345678)throw new IOException("header");
            strings=u32(56);stringOff=u32(60);checkTable(strings,stringOff,4);
            types=u32(64);typeOff=u32(68);checkTable(types,typeOff,4);
            protos=u32(72);protoOff=u32(76);checkTable(protos,protoOff,12);
            fields=u32(80);fieldOff=u32(84);checkTable(fields,fieldOff,8);
            methods=u32(88);methodOff=u32(92);checkTable(methods,methodOff,8);
            classes=u32(96);classOff=u32(100);checkTable(classes,classOff,32);
        }
        void range(int o,int n)throws IOException{if(o<0||n<0||(long)o+n>b.length)throw new IOException("bounds");}
        void checkTable(int n,int o,int stride)throws IOException{if(n<0||n>2000000||o<0||(long)o+(long)n*stride>b.length)throw new IOException("table");}
        int u32(int o)throws IOException{range(o,4);int v=(b[o]&255)|((b[o+1]&255)<<8)|((b[o+2]&255)<<16)|((b[o+3]&255)<<24);if(v<0)throw new IOException("unsigned overflow");return v;}
        int u16(int o)throws IOException{range(o,2);return (b[o]&255)|((b[o+1]&255)<<8);}
        int uleb(int[] p)throws IOException{
            long n=0;
            for(int i=0;i<5;i++){range(p[0],1);int x=b[p[0]++]&255;n|=(long)(x&127)<<(7*i);if((x&128)==0){if(n>Integer.MAX_VALUE)throw new IOException("uleb");return(int)n;}}
            throw new IOException("uleb");
        }
        String string(int id)throws IOException{
            if(id<0||id>=strings)throw new IOException("string index");
            int[] p={u32(stringOff+4*id)};uleb(p);
            int s=p[0],e=s;
            while(e<b.length&&b[e]!=0&&e-s<4096)e++;
            if(e>=b.length||b[e]!=0)throw new IOException("string length");
            return new String(b,s,e-s,StandardCharsets.UTF_8).replace('\n',' ').replace('\r',' ');
        }
        String type(int id)throws IOException{if(id<0||id>=types)throw new IOException("type index");return string(u32(typeOff+4*id));}
        String fieldSignature(int id)throws IOException{
            if(id<0||id>=fields)throw new IOException("field index");
            int f=fieldOff+8*id;
            return string(u32(f+4))+" : "+type(u16(f+2));
        }
        String signature(int id)throws IOException{
            if(id<0||id>=methods)throw new IOException("method index");
            int m=methodOff+id*8,pi=u16(m+2);
            if(pi>=protos)throw new IOException("proto index");
            int p=protoOff+pi*12,params=u32(p+8);
            StringBuilder s=new StringBuilder(string(u32(m+4))).append('(');
            if(params!=0){
                int n=u32(params);if(n>128)throw new IOException("parameter count");
                range(params+4,n*2);
                for(int i=0;i<n;i++){if(i>0)s.append(", ");s.append(type(u16(params+4+2*i)));}
            }
            return s.append(") -> ").append(type(u32(p+4))).toString();
        }
    }
}
