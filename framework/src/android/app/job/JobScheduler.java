/*
 * Copyright (C) 2014 The Android Open Source Project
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
 * limitations under the License
 */
// Derived from AOSP frameworks/base/apex/jobscheduler/framework/java/android/app/job/JobScheduler.java @ android-15.0.0_r36
package android.app.job;

/**
 * The base of the {@code jobscheduler} service, with AOSP's defaults for members a scheduler
 * may leave out; {@link JobSchedulerImpl} is the app's scheduler.
 */
public abstract class JobScheduler {
    public static final int PENDING_JOB_REASON_APP = 1;
    public static final int PENDING_JOB_REASON_APP_STANDBY = 2;
    public static final int PENDING_JOB_REASON_BACKGROUND_RESTRICTION = 3;
    public static final int PENDING_JOB_REASON_CONSTRAINT_BATTERY_NOT_LOW = 4;
    public static final int PENDING_JOB_REASON_CONSTRAINT_CHARGING = 5;
    public static final int PENDING_JOB_REASON_CONSTRAINT_CONNECTIVITY = 6;
    public static final int PENDING_JOB_REASON_CONSTRAINT_CONTENT_TRIGGER = 7;
    public static final int PENDING_JOB_REASON_CONSTRAINT_DEADLINE = 16;
    public static final int PENDING_JOB_REASON_CONSTRAINT_DEVICE_IDLE = 8;
    public static final int PENDING_JOB_REASON_CONSTRAINT_MINIMUM_LATENCY = 9;
    public static final int PENDING_JOB_REASON_CONSTRAINT_PREFETCH = 10;
    public static final int PENDING_JOB_REASON_CONSTRAINT_STORAGE_NOT_LOW = 11;
    public static final int PENDING_JOB_REASON_DEVICE_STATE = 12;
    public static final int PENDING_JOB_REASON_EXECUTING = -1;
    public static final int PENDING_JOB_REASON_INVALID_JOB_ID = -2;
    public static final int PENDING_JOB_REASON_JOB_SCHEDULER_OPTIMIZATION = 13;
    public static final int PENDING_JOB_REASON_QUOTA = 14;
    public static final int PENDING_JOB_REASON_UNDEFINED = 0;
    public static final int PENDING_JOB_REASON_USER = 15;
    public static final int RESULT_FAILURE = 0;
    public static final int RESULT_SUCCESS = 1;
    public JobScheduler() {
    }
    public boolean canRunUserInitiatedJobs() {
        return false;
    }
    public abstract void cancel(int p0);
    public abstract void cancelAll();
    public void cancelInAllNamespaces() {
        throw new RuntimeException("Not implemented. Must override in a subclass.");
    }
    public abstract int enqueue(android.app.job.JobInfo p0, android.app.job.JobWorkItem p1);
    public android.app.job.JobScheduler forNamespace(String p0) {
        throw new RuntimeException("Not implemented. Must override in a subclass.");
    }
    public abstract java.util.List<android.app.job.JobInfo> getAllPendingJobs();
    public String getNamespace() {
        throw new RuntimeException("Not implemented. Must override in a subclass.");
    }
    public abstract android.app.job.JobInfo getPendingJob(int p0);
    public int getPendingJobReason(int p0) {
        return PENDING_JOB_REASON_UNDEFINED;
    }
    public int[] getPendingJobReasons(int p0) {
        return new int[] {PENDING_JOB_REASON_UNDEFINED};
    }
    public java.util.List<android.app.job.PendingJobReasonsInfo> getPendingJobReasonsHistory(int p0) {
        throw new droiduin.NotImplemented("android.app.job.JobScheduler#getPendingJobReasonsHistory(int)");
    }
    public java.util.Map<java.lang.String, java.util.List<android.app.job.JobInfo>> getPendingJobsInAllNamespaces() {
        throw new RuntimeException("Not implemented. Must override in a subclass.");
    }
    public abstract int schedule(android.app.job.JobInfo p0);
}
