/*
* Apache 2.0 License
*
* Licensed under the Apache License, Version 2.0 (the "License");
* you may not use this file except in compliance with the License.
* You may obtain a copy of the License at
*
*   http://www.apache.org/licenses/LICENSE-2.0
*
* Unless required by applicable law or agreed to in writing, software
* distributed under the License is distributed on an "AS IS" BASIS,
* WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
* See the License for the specific language governing permissions and
* limitations under the License.
*/


package io.py2nium.server.utils;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.py2nium.server.model.api.MatchImageModel;
import io.py2nium.server.model.api.MatchListImagesModel;
import io.py2nium.server.model.api.MatchResultModel;

public class ImageLocator {
    public static MatchResultModel[] matchImage(MatchImageModel model) {
        String[] templateCvProcessingCodes = model.templateCvProcessingCodes != null ? model.templateCvProcessingCodes.toArray(new String[0]) : new String[0];
        String[] screenCvProcessingCodes = model.screenCvProcessingCodes != null ? model.screenCvProcessingCodes.toArray(new String[0]) : new String[0];

        Bitmap sourceBitmap = null;
        Bitmap templateBitmap = null;
        String result;
        try {
            sourceBitmap = ScreenshotHelper.takeScreenshot(null, model.captureDisplayId);
            if (sourceBitmap == null) {
                throw new RuntimeException("Failed to decode or capture source bitmap");
            }

            if (model.encodedImage != null) {
                byte[] imageBytes = Base64.decode(model.encodedImage, Base64.DEFAULT);
                templateBitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length);
                if (templateBitmap == null) {
                    throw new RuntimeException("Failed to decode template bitmap from base64 payload");
                }
            } else {
                validateReadableFile(model.imagePath);
                templateBitmap = BitmapFactory.decodeFile(model.imagePath);
                if (templateBitmap == null) {
                    throw new RuntimeException("Failed to decode template bitmap from path: " + model.imagePath);
                }
            }

            result = matchImage(sourceBitmap, templateBitmap, model.findFirstMatchOnly, model.threshold, screenCvProcessingCodes, templateCvProcessingCodes);
        } finally {
            if (templateBitmap != null && !templateBitmap.isRecycled()) {
                templateBitmap.recycle();
            }
            if (sourceBitmap != null && !sourceBitmap.isRecycled()) {
                sourceBitmap.recycle();
            }
        }

        if (result != null && result.contains("ERROR(")) {
            throw new RuntimeException(result);
        }
        if (result == null || result.isEmpty()) {
            return new MatchResultModel[0];
        }

        String[] resultArray = result.split("\\|");
        MatchResultModel[] matchResults = new MatchResultModel[resultArray.length];
        for (int i = 0; i < resultArray.length; i++) {
            String[] parts = resultArray[i].split(",");
            MatchResultModel matchResult = new MatchResultModel();
            matchResult.x = Integer.parseInt(parts[0]);
            matchResult.y = Integer.parseInt(parts[1]);
            matchResult.width = Integer.parseInt(parts[2]);
            matchResult.height = Integer.parseInt(parts[3]);
            matchResults[i] = matchResult;
        }

        return matchResults;
    }

    public static MatchResultModel matchListImages(MatchListImagesModel model) {
        String[] templateCvProcessingCodes = model.templateCvProcessingCodes != null ? model.templateCvProcessingCodes.toArray(new String[0]) : new String[0];
        String[] screenCvProcessingCodes = model.screenCvProcessingCodes != null ? model.screenCvProcessingCodes.toArray(new String[0]) : new String[0];

        String[] imagePaths;
        if (model.imageFolder != null) {
            imagePaths = listReadableImagesInFolder(model.imageFolder);
        } else {
            imagePaths = model.imagePaths;
            validateAnyReadableFile(imagePaths);
        }
        if (imagePaths == null || imagePaths.length == 0) {
            throw new RuntimeException("No image paths found");
        }

        Bitmap sourceBitmap = ScreenshotHelper.takeScreenshot(null, model.captureDisplayId);
        String result;

        try {
            if (sourceBitmap == null) {
                throw new RuntimeException("Failed to capture source bitmap");
            }
            result = matchListImages(sourceBitmap, imagePaths, model.threshold, screenCvProcessingCodes, templateCvProcessingCodes);
        } finally {
            if (sourceBitmap != null && !sourceBitmap.isRecycled()) {
                sourceBitmap.recycle();
            }
        }

        if (result != null && result.contains("ERROR(")) {
            throw new RuntimeException(result);
        }

        if (result == null || result.isEmpty()) {
            return null;
        }

        String[] parts = result.split(",");
        MatchResultModel matchResult = new MatchResultModel();
        matchResult.imagePath = parts[0];
        matchResult.x = Integer.parseInt(parts[1]);
        matchResult.y = Integer.parseInt(parts[2]);
        matchResult.width = Integer.parseInt(parts[3]);
        matchResult.height = Integer.parseInt(parts[4]);

        return matchResult;
    }

    static void validateReadableFile(String imagePath) {
        File file = new File(imagePath);
        if (!file.exists()) {
            throw new RuntimeException("Template image does not exist: " + imagePath);
        }
        if (!file.isFile()) {
            throw new RuntimeException("Template image path is not a file: " + imagePath);
        }
        if (!file.canRead()) {
            throw new RuntimeException("Template image is not readable (check storage permissions): " + imagePath);
        }
    }

    static String[] listReadableImagesInFolder(String folderPath) {
        File folder = new File(folderPath);
        if (!folder.exists() || !folder.isDirectory()) {
            throw new RuntimeException("Template image folder does not exist or is not a directory: " + folderPath);
        }
        if (!folder.canRead()) {
            throw new RuntimeException("Template image folder is not readable (check storage permissions): " + folderPath);
        }
        File[] imageFiles = folder.listFiles((dir, name) -> {
            String fileName = name.toLowerCase(Locale.ROOT);
            return fileName.endsWith(".png") || fileName.endsWith(".jpg") || fileName.endsWith(".jpeg");
        });
        if (imageFiles == null) {
            throw new RuntimeException("Failed to list template image folder (check storage permissions): " + folderPath);
        }
        List<String> paths = new ArrayList<>();
        for (File imageFile : imageFiles) {
            if (imageFile.isFile() && imageFile.canRead()) {
                paths.add(imageFile.getAbsolutePath());
            }
        }
        return paths.toArray(new String[0]);
    }

    static void validateAnyReadableFile(String[] imagePaths) {
        if (imagePaths == null || imagePaths.length == 0) {
            return;
        }
        for (String path : imagePaths) {
            if (path != null) {
                File file = new File(path);
                if (file.isFile() && file.canRead()) {
                    return;
                }
            }
        }
        throw new RuntimeException("No readable template images found (check paths and storage permissions)");
    }

    private static native String matchImage(Bitmap sourceBitmap, Bitmap templateBitmap, boolean findFirst, double threshold, String[] screenCvProcessingCodes, String[] templateCvProcessingCodes);

    private static native String matchListImages(Bitmap sourceBitmap, String[] templateImagePaths, double threshold, String[] screenCvProcessingCodes, String[] templateCvProcessingCodes);
}
