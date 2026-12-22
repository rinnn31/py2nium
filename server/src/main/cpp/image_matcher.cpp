#include <algorithm>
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
        const int rows = result.rows;
        const int cols = result.cols;
        for (int y = 0; y < rows; y++) {
            const float* row = result.ptr<float>(y);
            const int yStart = std::max(0, y - 2);
            const int yEnd = std::min(rows - 1, y + 2);
            for (int x = 0; x < cols; x++) {
                const float val = row[x];
                if (val < threshold) {
                    continue;
                }

                const int xStart = std::max(0, x - 2);
                const int xEnd = std::min(cols - 1, x + 2);
                bool isMax = true;
                for (int ny = yStart; ny <= yEnd && isMax; ny++) {
                    const float* nRow = result.ptr<float>(ny);
                    for (int nx = xStart; nx <= xEnd; nx++) {
                        if (nRow[nx] > val) {
                            isMax = false;
                            break;
                        }
                    }
                }

                if (isMax) {
                    results.emplace_back(x, y);
                }
            }
        }
    }

    return results;
}