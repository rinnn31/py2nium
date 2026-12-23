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
            } else {
                templateBitmap = BitmapFactory.decodeFile(model.imagePath);
            }
            if (templateBitmap == null) {
                throw new RuntimeException("Failed to decode template bitmap from path: " + model.imagePath);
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

        String[] imagePaths = null;
        if (model.imageFolder != null) {
            List<String> temp = new ArrayList<>();

            File imageFolder = new File(model.imageFolder);
            if (imageFolder.exists() && imageFolder.isDirectory()) {
                File[] imageFiles = imageFolder.listFiles((dir, name) -> {
                    String fileName = name.toLowerCase(Locale.ROOT);
                    return fileName.endsWith(".png") || fileName.endsWith(".jpg") || fileName.endsWith(".jpeg");
                });
                if (imageFiles != null) {
                    for (File imageFile : imageFiles) {
                        temp.add(imageFile.getAbsolutePath());
                    }
                }
            }
            imagePaths = temp.toArray(new String[0]);
        } else {
            imagePaths = model.imagePaths;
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

    private static native String matchImage(Bitmap sourceBitmap, Bitmap templateBitmap, boolean findFirst, double threshold, String[] screenCvProcessingCodes, String[] templateCvProcessingCodes);

    private static native String matchListImages(Bitmap sourceBitmap, String[] templateImagePaths, double threshold, String[] screenCvProcessingCodes, String[] templateCvProcessingCodes);
}
