/*
 * Copyright (C) 2021 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/core/java/android/app/GameManager.java and
// services/core/java/com/android/server/app/GameManagerService.java @ android-15.0.0_r36

package android.app;

import android.content.Context;
import android.content.pm.ApplicationInfo;

/**
 * The GameManager allows system apps to modify and query the game mode of apps.
 *
 * <p>Nobody here sets a game mode (that needs {@code MANAGE_GAME_MODE}), so a game gets
 * GameManagerService's default, {@link #GAME_MODE_STANDARD}, and any other app
 * {@link #GAME_MODE_UNSUPPORTED}. Game state hints reach no power HAL.
 */
public final class GameManager {
    /**
     * Game mode is not supported for this application.
     */
    public static final int GAME_MODE_UNSUPPORTED = 0;

    /**
     * Standard game mode means the platform will use the game's default
     * performance characteristics.
     */
    public static final int GAME_MODE_STANDARD = 1;

    /**
     * Performance game mode maximizes the game's performance.
     * <p>
     * This game mode is highly likely to increase battery consumption.
     */
    public static final int GAME_MODE_PERFORMANCE = 2;

    /**
     * Battery game mode will save battery and give longer game play time.
     */
    public static final int GAME_MODE_BATTERY = 3;

    /**
     * Custom game mode that has user-provided configuration overrides.
     * <p>
     * Custom game mode is expected to be handled only by the platform using users'
     * preferred config. It is currently not allowed to opt in custom mode in game mode XML file nor
     * expected to perform app-based optimizations when activated.
     */
    public static final int GAME_MODE_CUSTOM = 4;

    private final Context mContext;

    private GameManager(Context context) {
        mContext = context;
    }

    @droiduin.Internal
    public static GameManager create(Context context) {
        return new GameManager(context);
    }

    /**
     * Return the user selected game mode for this application.
     * <p>
     * An application can use <code>android:isGame="true"</code> or
     * <code>android:appCategory="game"</code> to indicate that the application is a game. If an
     * application is not a game, always return {@link #GAME_MODE_UNSUPPORTED}.
     * <p>
     * Developers should call this API every time the application is resumed.
     * <p>
     * If a game's <code>targetSdkVersion</code> is {@link android.os.Build.VERSION_CODES#TIRAMISU}
     * or lower, and when the game mode is set to {@link #GAME_MODE_CUSTOM} which is available in
     * {@link android.os.Build.VERSION_CODES#UPSIDE_DOWN_CAKE} or newer, this API will return
     * {@link #GAME_MODE_STANDARD} instead for backward compatibility.
     */
    public int getGameMode() {
        // GameManagerService: UNSUPPORTED unless the app is a game, else the user's choice,
        // STANDARD when none was made. A CUSTOM choice never exists here.
        return mContext.getApplicationInfo().category == ApplicationInfo.CATEGORY_GAME
                ? GAME_MODE_STANDARD : GAME_MODE_UNSUPPORTED;
    }

    /**
     * Called by games to communicate the current state to the platform.
     * @param gameState An object set to the current state.
     */
    public void setGameState(GameState gameState) {
        // GameManagerService passes a game's state to the power HAL; there is none.
    }
}
