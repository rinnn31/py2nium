#include "image_preprocessing.h"

#include <functional>
#include <stdexcept>
#include <unordered_map>
#include <opencv2/opencv.hpp>
#include <android/bitmap.h>

namespace {
struct BitmapPixelsLock {
    JNIEnv* env;
    jobject bitmap;
    void* pixels;

    BitmapPixelsLock(JNIEnv* env, jobject bitmap) : env(env), bitmap(bitmap), pixels(nullptr) {
        if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
            throw std::runtime_error("Failed to lock bitmap pixels");
        }
    }

    ~BitmapPixelsLock() {
        if (pixels != nullptr) {
            AndroidBitmap_unlockPixels(env, bitmap);
        }
    }

    BitmapPixelsLock(const BitmapPixelsLock&) = delete;
    BitmapPixelsLock& operator=(const BitmapPixelsLock&) = delete;
};
} // namespace

using Handler = std::function<void(cv::Mat&, const std::vector<std::string>&)>;

std::unordered_map<std::string, Handler> handlers;

void initProcessor() {
    handlers["gray"] = [](cv::Mat& img, const std::vector<std::string>& params) {
        if (img.channels() == 3) {
            cv::cvtColor(img, img, cv::COLOR_BGR2GRAY);
        } else if (img.channels() == 4) {
            cv::cvtColor(img, img, cv::COLOR_BGRA2GRAY);
        }
    };
    handlers["blur"] = [](cv::Mat& img, const std::vector<std::string>& params) {
        int ksize = 5;
        double sigmaX = 0.0;
        if (params.size() >= 1) ksize = std::stoi(params[0]);
        if (ksize < 1) ksize = 1;
        if (ksize % 2 == 0) ksize++; // Ensure ksize is odd

        if (params.size() >= 2) sigmaX = std::stod(params[1]);
        cv::GaussianBlur(img, img, cv::Size(ksize, ksize), sigmaX);
    };
    handlers["scale"] = [](cv::Mat& img, const std::vector<std::string>& params) {
        double fx = 1.0, fy = 1.0;
        if (params.size() >= 1) fx = std::stod(params[0]);
        if (params.size() >= 2) fy = std::stod(params[1]);
        if (fx <= 0.0 || fy <= 0.0) return;
        cv::resize(img, img, cv::Size(), fx, fy);
    };
    handlers["rotate"] = [](cv::Mat& img, const std::vector<std::string>& params) {
        double angle = 0;
        if (!params.empty()) angle = std::stod(params[0]);
        cv::Point2f center(img.cols / 2.0F, img.rows / 2.0F);
        cv::Mat rot = cv::getRotationMatrix2D(center, angle, 1.0);
        cv::warpAffine(img, img, rot, img.size());
    };
    handlers["flip"] = [](cv::Mat& img, const std::vector<std::string>& params) {
        int flipCode = 0;
        if (!params.empty()) flipCode = std::stoi(params[0]);
        cv::flip(img, img, flipCode);
    };
    handlers["crop"] = [](cv::Mat& img, const std::vector<std::string>& params) {
        if (params.size() < 4) return;
        int x = std::stoi(params[0]);
        int y = std::stoi(params[1]);
        int width = std::stoi(params[2]);
        int height = std::stoi(params[3]);
        if (x < 0 || y < 0 || width <= 0 || height <= 0 || x + width > img.cols || y + height > img.rows) {
            return; // Invalid crop parameters
        }
        cv::Rect roi(x, y, width, height);
        img = img(roi).clone();
    };
}

std::vector<Operation> parsePreprocessSteps(JNIEnv *env, jobjectArray preprocessSteps) {
    std::vector<Operation> operations;
    if (preprocessSteps == nullptr) {
        return operations;
    }
    jsize stepCount = env->GetArrayLength(preprocessSteps);
    operations.reserve(static_cast<size_t>(stepCount));
    for (jsize i = 0; i < stepCount; ++i) {
        auto stepStr = (jstring) env->GetObjectArrayElement(preprocessSteps, i);
        if (stepStr == nullptr) {
            continue;
        }
        const char* stepCStr = env->GetStringUTFChars(stepStr, nullptr);
        if (stepCStr == nullptr) {
            env->DeleteLocalRef(stepStr);
            continue;
        }
        std::string step(stepCStr);
        env->ReleaseStringUTFChars(stepStr, stepCStr);
        env->DeleteLocalRef(stepStr);

        size_t pos = step.find(':');
        if (pos == std::string::npos) {
            operations.emplace_back(step, std::vector<std::string>{});
        } else {
            std::string name = step.substr(0, pos);
            std::vector<std::string> params;
            size_t start = pos + 1;
            while (start < step.size()) {
                size_t end = step.find(',', start);
                if (end == std::string::npos) end = step.size();
                params.push_back(step.substr(start, end - start));
                start = end + 1;
            }
            operations.emplace_back(name, params);
        }
    }
    return operations;
}

void preprocessImage(cv::Mat& img, const std::vector<Operation>& preprocessSteps, size_t startIndex) {
    if (img.empty() || startIndex >= preprocessSteps.size()) {
        return;
    }
    for (size_t i = startIndex; i < preprocessSteps.size(); ++i) {
        const auto& op = preprocessSteps[i];
        auto it = handlers.find(op.name);
        if (it != handlers.end()) {
            it->second(img, op.params);
        }
    }
}

cv::Mat getBmpMat(JNIEnv* env, jobject bitmap, bool directGray) {
    if (bitmap == nullptr) {
        throw std::runtime_error("Bitmap is null");
    }
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        throw std::runtime_error("Failed to get bitmap info");
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        throw std::runtime_error("Bitmap format is not RGBA_8888");
    }

    BitmapPixelsLock lock(env, bitmap);
    cv::Mat mat(info.height, info.width, CV_8UC4, lock.pixels, info.stride);
    cv::Mat result;
    cv::cvtColor(mat, result, directGray ? cv::COLOR_RGBA2GRAY : cv::COLOR_RGBA2BGR);
    return result;
}

cv::Mat getBmpMatFromPath(const std::string& path, bool directGray) {
    return cv::imread(path, directGray ? cv::IMREAD_GRAYSCALE : cv::IMREAD_COLOR);
}