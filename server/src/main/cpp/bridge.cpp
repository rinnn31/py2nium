#include <jni.h>

#include "image_preprocessing.h"
#include "image_matcher.h"

JNIEXPORT jint JNICALL
JNI_OnLoad(JavaVM* vm, void* reserved)
{
    // Init processor handlers
    initProcessor();
    return JNI_VERSION_1_6;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_io_py2nium_server_utils_ImageLocator_matchImage(JNIEnv* env, jclass clazz, jobject srcBitmap, jobject tempBitmap, jboolean returnBestOnly, jdouble threshold, jobjectArray srcPreprocessSteps, jobjectArray tempPreprocessSteps) {
    try {
        auto srcProcessSteps = parsePreprocessSteps(env, srcPreprocessSteps);
        auto tempProcessSteps = parsePreprocessSteps(env, tempPreprocessSteps);
        bool srcDirectGray = !srcProcessSteps.empty() && srcProcessSteps[0].name == "gray";
        bool tempDirectGray = !tempProcessSteps.empty() && tempProcessSteps[0].name == "gray";

        cv::Mat src = getBmpMat(env, srcBitmap, srcDirectGray);
        cv::Mat temp = getBmpMat(env, tempBitmap, tempDirectGray);
        preprocessImage(src, srcProcessSteps, srcDirectGray ? 1 : 0);
        preprocessImage(temp, tempProcessSteps, tempDirectGray ? 1 : 0);

        std::vector<Point> results = matchImage(src, temp, returnBestOnly, threshold);

        std::string resultsStr;
        resultsStr.reserve(results.size() * 24);
        const std::string dims = "," + std::to_string(temp.cols) + "," + std::to_string(temp.rows);
        for (size_t i = 0; i < results.size(); ++i) {
            if (i > 0) {
                resultsStr.push_back('|');
            }
            resultsStr.append(std::to_string(results[i].x))
                      .append(",")
                      .append(std::to_string(results[i].y))
                      .append(dims);
        }

        return env->NewStringUTF(resultsStr.c_str());
    } catch (const std::exception &e) {
        std::string errorMsg = "ERROR(\"" + std::string(e.what()) + "\")";
        return env->NewStringUTF(errorMsg.c_str());
    } catch (...) {
        return env->NewStringUTF("ERROR(\"Unknown native error\")");
    }
}

extern "C"
JNIEXPORT jstring JNICALL
Java_io_py2nium_server_utils_ImageLocator_matchListImages(JNIEnv* env, jclass clazz, jobject srcBitmap, jobjectArray tempBitmaps, jdouble threshold, jobjectArray srcPreprocessSteps, jobjectArray tempPreprocessSteps) {
    try {
        if (tempBitmaps == nullptr) {
            return env->NewStringUTF("");
        }
        auto srcProcessSteps = parsePreprocessSteps(env, srcPreprocessSteps);
        auto tempProcessSteps = parsePreprocessSteps(env, tempPreprocessSteps);
        bool srcDirectGray = !srcProcessSteps.empty() && srcProcessSteps[0].name == "gray";
        bool tempDirectGray = !tempProcessSteps.empty() && tempProcessSteps[0].name == "gray";

        cv::Mat src = getBmpMat(env, srcBitmap, srcDirectGray);
        preprocessImage(src, srcProcessSteps, srcDirectGray ? 1 : 0);

        cv::Mat resultBuf;
        jsize tempCount = env->GetArrayLength(tempBitmaps);
        for (jsize i = 0; i < tempCount; ++i) {
            auto bitmapPath = (jstring) env->GetObjectArrayElement(tempBitmaps, i);
            if (bitmapPath == nullptr) {
                continue;
            }
            const char* pathChars = env->GetStringUTFChars(bitmapPath, nullptr);
            if (pathChars == nullptr) {
                env->DeleteLocalRef(bitmapPath);
                continue;
            }
            std::string pathStr(pathChars);
            env->ReleaseStringUTFChars(bitmapPath, pathChars);
            env->DeleteLocalRef(bitmapPath);

            cv::Mat temp = getBmpMatFromPath(pathStr, tempDirectGray);
            if (temp.empty()) {
                continue;
            }
            preprocessImage(temp, tempProcessSteps, tempDirectGray ? 1 : 0);

            std::vector<Point> results = matchImage(src, temp, true, threshold, &resultBuf);
            if (results.empty()) {
                continue;
            }

            std::string resultStr = pathStr + "," + std::to_string(results[0].x) + "," +
                                    std::to_string(results[0].y) + "," + std::to_string(temp.cols) + "," + std::to_string(temp.rows);
            return env->NewStringUTF(resultStr.c_str());
        }

        return env->NewStringUTF("");
    } catch (const std::exception &e) {
        std::string errorMsg = "ERROR(\"" + std::string(e.what()) + "\")";
        return env->NewStringUTF(errorMsg.c_str());
    } catch (...) {
        return env->NewStringUTF("ERROR(\"Unknown native error\")");
    }
}