package com.smartcut.app;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.smartcut.data.AppSettings;
import com.smartcut.data.Repository;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Holds the database, repository, background executor and the optimization runner. */
public final class SmartCutApp extends Application {
    private static SmartCutApp instance;
    private DbHelper helper;
    private Repository repo;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private OptimizationRunner runner;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        openDb();
        runner = new OptimizationRunner(this);
    }

    public static SmartCutApp get() {
        return instance;
    }

    public static SmartCutApp of(Context c) {
        return (SmartCutApp) c.getApplicationContext();
    }

    synchronized void openDb() {
        helper = new DbHelper(this);
        repo = new Repository(new AndroidDb(helper.getWritableDatabase()));
    }

    synchronized void closeDb() {
        if (helper != null) helper.close();
        helper = null;
        repo = null;
    }

    public synchronized Repository repo() {
        if (repo == null) openDb();
        return repo;
    }

    public OptimizationRunner runner() {
        return runner;
    }

    public void bg(Runnable r) {
        executor.execute(r);
    }

    public void ui(Runnable r) {
        main.post(r);
    }

    public AppSettings settings() {
        return repo().getAppSettings();
    }

    // ---- current project (UI state) ----
    private SharedPreferences prefs() {
        return getSharedPreferences("ui", MODE_PRIVATE);
    }

    public String currentProjectId() {
        String id = prefs().getString("project", null);
        if (id != null && repo().findProject(id) == null) id = null;
        return id;
    }

    public void setCurrentProject(String id) {
        prefs().edit().putString("project", id).apply();
    }

    public String selectedSolutionId() {
        return prefs().getString("solution", null);
    }

    public void setSelectedSolution(String id) {
        prefs().edit().putString("solution", id).apply();
    }
}
