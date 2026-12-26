#include <jni.h>
#include <string>
#include <vector>

std::string getGatewayAddress() {
    return "https://api.mewserver.ru";
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_rds_mews_GatewayAddressProvider_getGatewayAddress (
        JNIEnv* env,
        jobject /* this */) {
    std::string address = getGatewayAddress();
    return env->NewStringUTF(address.c_str());
}
