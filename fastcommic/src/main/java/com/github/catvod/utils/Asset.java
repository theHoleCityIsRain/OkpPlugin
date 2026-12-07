package com.github.catvod.utils;

import android.util.Log;

import com.github.catvod.Init;

import java.io.InputStream;

public class Asset {

    public static InputStream open(String fileName) {
        try {
            return Init.context().getAssets().open(fileName.replace("assets://", ""));
        } catch (Exception e) {
            Log.e("assetError",e.getMessage());
            return null;
        }
    }

    public static String read(String fileName) {
        try {
            return Path.read(open(fileName));
        } catch (Exception e) {
            Log.e("assetError",e.getMessage());
            return "";
        }
    }
}
