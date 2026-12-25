#include <jni.h>
#include <srt/srt.h>
#include <netdb.h>
#include <sys/socket.h>
#include <mutex>
#include <cstring>
#include <cstdio>
#include <vector>
#include <chrono>
#include <thread>
#include <syslog.h>

namespace {
std::once_flag init_flag;
int initialized=-1;
void fail(JNIEnv* env,const char* msg) {
    if(!env->ExceptionCheck()) {
        jclass ex=env->FindClass("java/io/IOException");
        if(ex)env->ThrowNew(ex,msg);
    }
}
struct Wipe {
    std::vector<char> data;
    explicit Wipe(size_t n):data(n){}
    ~Wipe(){for(volatile char& c:data)c=0;}
};
template<typename T> bool opt(SRTSOCKET s,SRT_SOCKOPT o,const T& x) {
    return srt_setsockflag(s,o,&x,sizeof(x))==0;
}
bool options(SRTSOCKET s,const Wipe& id,const Wipe& key,int latency) {
    SRT_TRANSTYPE type=SRTT_LIVE;
    bool on=true;
    int payload=1316,keylen=32,timeout=3500;
    return opt(s,SRTO_TRANSTYPE,type)&&opt(s,SRTO_SENDER,on)&&opt(s,SRTO_MESSAGEAPI,on)&&
        opt(s,SRTO_PAYLOADSIZE,payload)&&opt(s,SRTO_PBKEYLEN,keylen)&&
        opt(s,SRTO_ENFORCEDENCRYPTION,on)&&opt(s,SRTO_LATENCY,latency)&&
        opt(s,SRTO_CONNTIMEO,timeout)&&opt(s,SRTO_SNDTIMEO,timeout)&&
        srt_setsockflag(s,SRTO_STREAMID,id.data.data(),static_cast<int>(id.data.size()))==0&&
        srt_setsockflag(s,SRTO_PASSPHRASE,key.data.data(),static_cast<int>(key.data.size()))==0;
}
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_sailinguk_racecam_video_NativeSrtPublisher_nativeOpen(JNIEnv* env,jclass,jstring host,
        jint port,jbyteArray stream,jbyteArray secret,jint latency) {
    std::call_once(init_flag,[]{initialized=srt_startup();if(initialized==0)srt_setloglevel(LOG_ERR);});
    if(initialized!=0||!host||!stream||!secret||port<1||port>65535||
       env->GetArrayLength(secret)!=43||env->GetArrayLength(stream)<50||env->GetArrayLength(stream)>240) {
        fail(env,"SRT initialization or grant invalid");return 0;
    }
    Wipe id(env->GetArrayLength(stream)),key(env->GetArrayLength(secret));
    env->GetByteArrayRegion(stream,0,id.data.size(),reinterpret_cast<jbyte*>(id.data.data()));
    env->GetByteArrayRegion(secret,0,key.data.size(),reinterpret_cast<jbyte*>(key.data.data()));
    if(env->ExceptionCheck())return 0;
    const char* hostname=env->GetStringUTFChars(host,nullptr);
    if(!hostname)return 0;
    addrinfo hints{},*addrs=nullptr;
    hints.ai_family=AF_UNSPEC;hints.ai_socktype=SOCK_DGRAM;hints.ai_protocol=IPPROTO_UDP;
    char service[6];std::snprintf(service,sizeof(service),"%d",port);
    int resolved=getaddrinfo(hostname,service,&hints,&addrs);
    env->ReleaseStringUTFChars(host,hostname);
    if(resolved!=0){fail(env,"SRT receiver DNS resolution failed");return 0;}
    SRTSOCKET result=SRT_INVALID_SOCK;
    // Bound failover to four resolved endpoints, preferring IPv6.
    int attempts=0;
    for(int family:{AF_INET6,AF_INET}) {
        for(auto* a=addrs;a&&attempts<4;a=a->ai_next) {
            if(a->ai_family!=family)continue;
            attempts++;
            SRTSOCKET s=srt_create_socket();
            if(s==SRT_INVALID_SOCK)continue;
            if(options(s,id,key,latency)&&srt_connect(s,a->ai_addr,a->ai_addrlen)==0) {
                for(int n=0;n<25;n++){
                    int state=0,len=sizeof(state);
                    if(srt_getsockflag(s,SRTO_SNDKMSTATE,&state,&len)!=0)break;
                    if(state==SRT_KM_S_SECURED){result=s;break;}
                    if(state!=SRT_KM_S_SECURING)break;
                    std::this_thread::sleep_for(std::chrono::milliseconds(20));
                }
                if(result!=SRT_INVALID_SOCK)break;
            }
            srt_close(s);
        }
        if(result!=SRT_INVALID_SOCK)break;
    }
    freeaddrinfo(addrs);
    if(result==SRT_INVALID_SOCK){fail(env,"Authenticated encrypted SRT negotiation failed");return 0;}
    return static_cast<jlong>(result)+1;
}
extern "C" JNIEXPORT void JNICALL
Java_org_sailinguk_racecam_video_NativeSrtPublisher_nativeSend(JNIEnv* env,jclass,jlong handle,
        jbyteArray bytes,jint offset,jint count) {
    if(handle<=0||!bytes||offset<0||count<=0||count>1316||count%188||
       offset>env->GetArrayLength(bytes)-count) {fail(env,"Invalid SRT payload");return;}
    char packet[1316];
    env->GetByteArrayRegion(bytes,offset,count,reinterpret_cast<jbyte*>(packet));
    if(env->ExceptionCheck())return;
    if(srt_sendmsg(static_cast<SRTSOCKET>(handle-1),packet,count,-1,1)!=count)
        fail(env,"SRT send failed");
}
extern "C" JNIEXPORT void JNICALL
Java_org_sailinguk_racecam_video_NativeSrtPublisher_nativeClose(JNIEnv*,jclass,jlong handle) {
    if(handle>0)srt_close(static_cast<SRTSOCKET>(handle-1));
}
