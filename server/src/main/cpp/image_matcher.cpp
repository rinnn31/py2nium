#include "image_matcher.h"

std::vector<Point> matchImage(const cv::Mat& src, const cv::Mat& temp, bool returnBestOnly, double threshold, cv::Mat* reusableResult) {
    std::vector<Point> results;
    if (src.empty() || temp.empty() || temp.cols > src.cols || temp.rows > src.rows || src.type() != temp.type()) {
        return results;
    }

    cv::Mat localResult;
    cv::Mat& result = reusableResult != nullptr ? *reusableResult : localResult;
    cv::matchTemplate(src, temp, result, cv::TM_CCOEFF_NORMED);

    if (returnBestOnly) {
        double maxVal;
        cv::Point maxLoc;
        cv::minMaxLoc(result, nullptr, &maxVal, nullptr, &maxLoc);
        if (maxVal >= threshold) {
            results.emplace_back(maxLoc.x, maxLoc.y);
        }
    } else {
        cv::Mat dilated;
        const cv::Mat kernel = cv::getStructuringElement(cv::MORPH_RECT, cv::Size(5, 5));
        cv::dilate(result, dilated, kernel, cv::Point(-1, -1), 1, cv::BORDER_REPLICATE);

        const int rows = result.rows;
        const int cols = result.cols;
        for (int y = 0; y < rows; y++) {
            const float* row = result.ptr<float>(y);
            const float* dRow = dilated.ptr<float>(y);
            for (int x = 0; x < cols; x++) {
                const float val = row[x];
                if (val >= threshold && val == dRow[x]) {
                    results.emplace_back(x, y);
                }
            }
        }
    }

    return results;
}