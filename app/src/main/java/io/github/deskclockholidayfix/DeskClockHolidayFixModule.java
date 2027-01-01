package io.github.deskclockholidayfix;

import android.app.job.JobParameters;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

public class DeskClockHolidayFixModule extends XposedModule {

    private static final String TAG = "DeskClockHolidayFix";
    private static final String TARGET_PACKAGE = "com.android.deskclock";
    private static final String KEY_HOLIDAY_UPDATE = "holiday_update";

    private static final ThreadLocal<Integer> FORCE_DOMESTIC_DEPTH =
            ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Integer> ALLOW_HOLIDAY_NET_DEPTH =
            ThreadLocal.withInitial(() -> 0);

    private final AtomicBoolean hooked = new AtomicBoolean(false);

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        String processName = param.getProcessName();
        if (!TARGET_PACKAGE.equals(processName) && !processName.startsWith(TARGET_PACKAGE + ":")) {
            detach();
        }
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!TARGET_PACKAGE.equals(param.getPackageName())) {
            return;
        }
        if (!hooked.compareAndSet(false, true)) {
            return;
        }

        ClassLoader cl = param.getClassLoader();
        int count = 0;

        try {
            // 1. Core scoped overrides: Util.isInternational() & UserNoticeUtil.isNetPermissionAgreed()
            count += hookIsInternational(cl);
            count += hookNetPermissionAgreed(cl);

            // 2. Scoped domestic repeat UI (Legal Workday / Legal Offday)
            count += hookScopedDomestic(cl,
                    "com.android.deskclock.alarm.RepeatAlarmController",
                    "initRepeatAlarmAdapterData");
            count += hookScopedDomestic(cl,
                    "com.android.deskclock.alarm.AlarmRepeatAdapter",
                    "setData", ArrayList.class, boolean.class);
            count += hookScopedDomestic(cl,
                    "com.android.deskclock.alarm.AlarmRepeatAdapter",
                    "setRepeatItemChecked", int.class);
            count += hookScopedDomestic(cl,
                    "com.android.deskclock.alarm.bedtime.BedtimeGuideActivity",
                    "initData");

            // 3. Scoped network permission for holiday selection, manual update, and scheduled job
            count += hookScopedHolidayNet(cl,
                    "com.android.deskclock.alarm.RepeatAlarmController",
                    "setLegalWorkDayOfWeek");
            count += hookScopedHolidayNet(cl,
                    "com.android.deskclock.alarm.RepeatAlarmController",
                    "setLegalOffDayOfWeek");
            count += hookJobSchedulerHolidayUpdate(cl);
            count += hookSettingsHolidayClick(cl);

            // 4. Initialize holiday database & background update job on app startup
            count += hookDeskClockAppOnCreate(cl);

            // 5. Restore "Update holiday data" preference in Settings
            count += hookSettingsCreatePreferences(cl);

            log(Log.INFO, TAG, "Installed " + count + " hook(s) in " + TARGET_PACKAGE);
            detach();
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to install hooks in " + TARGET_PACKAGE, t);
        }
    }

    private int hookIsInternational(ClassLoader cl) {
        try {
            Class<?> utilClass = Class.forName("com.android.deskclock.util.Util", false, cl);
            Method method = utilClass.getDeclaredMethod("isInternational");
            hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Integer depth = FORCE_DOMESTIC_DEPTH.get();
                        if (depth != null && depth > 0) {
                            return Boolean.FALSE;
                        }
                        return chain.proceed();
                    });
            return 1;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook Util.isInternational", t);
            return 0;
        }
    }

    private int hookNetPermissionAgreed(ClassLoader cl) {
        int count = 0;
        try {
            Class<?> noticeClass = Class.forName(
                    "com.android.deskclock.util.permission.UserNoticeUtil", false, cl);
            count += hookNetPermissionMethod(noticeClass, "isNetPermissionAgreed");
            count += hookNetPermissionMethod(noticeClass, "isNetPermissionAgreed", Context.class);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to load UserNoticeUtil", t);
        }
        return count;
    }

    private int hookNetPermissionMethod(Class<?> clazz, String name, Class<?>... params) {
        try {
            Method method = clazz.getDeclaredMethod(name, params);
            hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Integer depth = ALLOW_HOLIDAY_NET_DEPTH.get();
                        if (depth != null && depth > 0) {
                            return Boolean.TRUE;
                        }
                        return chain.proceed();
                    });
            return 1;
        } catch (NoSuchMethodException ignored) {
            return 0;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to hook UserNoticeUtil." + name, t);
            return 0;
        }
    }

    private int hookScopedDomestic(ClassLoader cl, String className, String methodName,
                                   Class<?>... params) {
        try {
            Class<?> clazz = Class.forName(className, false, cl);
            Method method = clazz.getDeclaredMethod(methodName, params);
            hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        int prev = getDepth(FORCE_DOMESTIC_DEPTH);
                        FORCE_DOMESTIC_DEPTH.set(prev + 1);
                        try {
                            return chain.proceed();
                        } finally {
                            FORCE_DOMESTIC_DEPTH.set(prev);
                        }
                    });
            return 1;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to hook " + className + "#" + methodName, t);
            return 0;
        }
    }

    private int hookScopedHolidayNet(ClassLoader cl, String className, String methodName,
                                     Class<?>... params) {
        try {
            Class<?> clazz = Class.forName(className, false, cl);
            Method method = clazz.getDeclaredMethod(methodName, params);
            hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        int prev = getDepth(ALLOW_HOLIDAY_NET_DEPTH);
                        ALLOW_HOLIDAY_NET_DEPTH.set(prev + 1);
                        try {
                            return chain.proceed();
                        } finally {
                            ALLOW_HOLIDAY_NET_DEPTH.set(prev);
                        }
                    });
            return 1;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to hook " + className + "#" + methodName, t);
            return 0;
        }
    }

    private int hookJobSchedulerHolidayUpdate(ClassLoader cl) {
        try {
            Class<?> serviceClass = Class.forName("com.android.deskclock.JobSchedulerService", false, cl);
            Class<?> jobUtilClass = Class.forName("com.android.deskclock.JobUtil", false, cl);
            Field holidayJobIdField = jobUtilClass.getDeclaredField("JOB_SCHEDULE_UPDATE_HOLIDAY_ID");
            holidayJobIdField.setAccessible(true);

            Method method = serviceClass.getDeclaredMethod("onStartJob", JobParameters.class);
            hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object arg0 = chain.getArg(0);
                        boolean isHolidayJob = false;
                        if (arg0 instanceof JobParameters) {
                            try {
                                int holidayJobId = holidayJobIdField.getInt(null);
                                isHolidayJob = ((JobParameters) arg0).getJobId() == holidayJobId;
                            } catch (Throwable ignored) {
                            }
                        }
                        if (!isHolidayJob) {
                            return chain.proceed();
                        }
                        int prev = getDepth(ALLOW_HOLIDAY_NET_DEPTH);
                        ALLOW_HOLIDAY_NET_DEPTH.set(prev + 1);
                        try {
                            return chain.proceed();
                        } finally {
                            ALLOW_HOLIDAY_NET_DEPTH.set(prev);
                        }
                    });
            return 1;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to hook JobSchedulerService.onStartJob", t);
            return 0;
        }
    }

    private int hookSettingsHolidayClick(ClassLoader cl) {
        try {
            Class<?> fragmentClass = Class.forName("com.android.deskclock.settings.SettingsFragment", false, cl);
            Class<?> prefClass = Class.forName("androidx.preference.Preference", false, cl);
            Method getKeyMethod = prefClass.getMethod("getKey");
            Method method = fragmentClass.getDeclaredMethod("onPreferenceClick", prefClass);

            hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object pref = chain.getArg(0);
                        boolean isHolidayPref = false;
                        if (pref != null) {
                            try {
                                Object key = getKeyMethod.invoke(pref);
                                isHolidayPref = KEY_HOLIDAY_UPDATE.equals(key);
                            } catch (Throwable ignored) {
                            }
                        }
                        if (!isHolidayPref) {
                            return chain.proceed();
                        }
                        int prev = getDepth(ALLOW_HOLIDAY_NET_DEPTH);
                        ALLOW_HOLIDAY_NET_DEPTH.set(prev + 1);
                        try {
                            return chain.proceed();
                        } finally {
                            ALLOW_HOLIDAY_NET_DEPTH.set(prev);
                        }
                    });
            return 1;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to hook SettingsFragment.onPreferenceClick", t);
            return 0;
        }
    }

    private int hookDeskClockAppOnCreate(ClassLoader cl) {
        try {
            Class<?> appClass = Class.forName("com.android.deskclock.DeskClockApp", false, cl);
            Method onCreate = appClass.getDeclaredMethod("onCreate");

            hook(onCreate)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        initHolidayAndScheduleJob(cl);
                        return result;
                    });
            return 1;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to hook DeskClockApp.onCreate", t);
            return 0;
        }
    }

    private void initHolidayAndScheduleJob(ClassLoader cl) {
        try {
            Class<?> holidayHelperClass = Class.forName(
                    "com.android.deskclock.addition.holiday.HolidayHelper", false, cl);
            Method initMethod = holidayHelperClass.getDeclaredMethod("init");
            initMethod.setAccessible(true);
            initMethod.invoke(null);

            Class<?> appClass = Class.forName("com.android.deskclock.DeskClockApp", false, cl);
            Field sContextField = appClass.getDeclaredField("sContext");
            sContextField.setAccessible(true);
            Context appContext = (Context) sContextField.get(null);

            Field sDEContextField = appClass.getDeclaredField("sDEContext");
            sDEContextField.setAccessible(true);
            Context deContext = (Context) sDEContextField.get(null);

            Field periodicField = appClass.getDeclaredField("sUpdateHolidayJobPeriodic");
            periodicField.setAccessible(true);
            long periodic = periodicField.getLong(null);

            Class<?> jobUtilClass = Class.forName("com.android.deskclock.JobUtil", false, cl);
            Field jobIdField = jobUtilClass.getDeclaredField("JOB_SCHEDULE_UPDATE_HOLIDAY_ID");
            jobIdField.setAccessible(true);
            int jobId = jobIdField.getInt(null);

            if (appContext != null) {
                Method startJob = jobUtilClass.getDeclaredMethod(
                        "startJobScheduler", Context.class, int.class, long.class);
                startJob.setAccessible(true);
                startJob.invoke(null, appContext, jobId, periodic);
            }

            Context syncContext = deContext != null ? deContext : appContext;
            if (syncContext != null) {
                syncHolidayIfStaleAsync(cl, syncContext, appContext != null ? appContext : syncContext);
            }
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to initialize holiday data or scheduler", t);
        }
    }

    private void syncHolidayIfStaleAsync(ClassLoader cl, Context deContext, Context appContext) {
        Thread thread = new Thread(() -> {
            try {
                // Allow HolidayHelper.init() AsyncTask to finish reading local data first
                Thread.sleep(2500L);

                Class<?> holidayHelperClass = Class.forName(
                        "com.android.deskclock.addition.holiday.HolidayHelper", false, cl);
                Method isInvalidMethod = holidayHelperClass.getDeclaredMethod(
                        "isHolidayDataInvalid", Context.class);
                isInvalidMethod.setAccessible(true);

                boolean invalid = Boolean.TRUE.equals(isInvalidMethod.invoke(null, deContext));
                if (!invalid) {
                    return;
                }

                Class<?> holidayUtilClass = Class.forName(
                        "com.android.deskclock.addition.holiday.HolidayUtil", false, cl);
                Method updateMethod = holidayUtilClass.getDeclaredMethod(
                        "updateHolidayData", Context.class);
                updateMethod.setAccessible(true);

                boolean updated = Boolean.TRUE.equals(updateMethod.invoke(null, deContext));
                if (updated) {
                    Class<?> holidayInstanceClass = Class.forName(
                            "com.android.deskclock.addition.holiday.HolidayInstance", false, cl);
                    Method getInstance = holidayInstanceClass.getDeclaredMethod(
                            "getInstance", Context.class);
                    getInstance.setAccessible(true);
                    Object instance = getInstance.invoke(null, deContext);

                    Method initData = holidayInstanceClass.getDeclaredMethod(
                            "initHolidayData", Context.class);
                    initData.setAccessible(true);
                    initData.invoke(instance, deContext);

                    Class<?> alarmHelperClass = Class.forName(
                            "com.android.deskclock.util.AlarmHelper", false, cl);
                    Method setNextAlert = alarmHelperClass.getDeclaredMethod(
                            "setNextAlert", Context.class);
                    setNextAlert.setAccessible(true);
                    setNextAlert.invoke(null, appContext);

                    log(Log.INFO, TAG, "Auto-synced latest official holiday data from Xiaomi server");
                }
            } catch (Throwable t) {
                log(Log.WARN, TAG, "Background holiday auto-sync skipped or failed", t);
            }
        }, "DeskClockHolidaySync");
        thread.setDaemon(true);
        thread.start();
    }

    private int hookSettingsCreatePreferences(ClassLoader cl) {
        try {
            Class<?> fragmentClass = Class.forName("com.android.deskclock.settings.SettingsFragment", false, cl);
            Class<?> prefClass = Class.forName("androidx.preference.Preference", false, cl);
            Class<?> prefGroupClass = Class.forName("androidx.preference.PreferenceGroup", false, cl);

            Field otherCatField = fragmentClass.getDeclaredField("mOtherPreferenceCategory");
            otherCatField.setAccessible(true);
            Field holidayPrefField = fragmentClass.getDeclaredField("mValueHolidayPreference");
            holidayPrefField.setAccessible(true);

            Method setVisible = prefClass.getMethod("setVisible", boolean.class);
            Method findPref = prefGroupClass.getMethod("findPreference", CharSequence.class);
            Method addPref = prefGroupClass.getMethod("addPreference", prefClass);

            Method onCreatePrefs = fragmentClass.getDeclaredMethod(
                    "onCreatePreferences", Bundle.class, String.class);

            hook(onCreatePrefs)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object fragment = chain.getThisObject();
                            Object otherCategory = otherCatField.get(fragment);
                            Object holidayPref = holidayPrefField.get(fragment);
                            if (otherCategory != null && holidayPref != null) {
                                setVisible.invoke(otherCategory, true);
                                if (findPref.invoke(otherCategory, KEY_HOLIDAY_UPDATE) == null) {
                                    addPref.invoke(otherCategory, holidayPref);
                                }
                                setVisible.invoke(holidayPref, true);
                            }
                        } catch (Throwable t) {
                            log(Log.WARN, TAG, "Failed to restore holiday_update preference", t);
                        }
                        return result;
                    });
            return 1;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to hook SettingsFragment.onCreatePreferences", t);
            return 0;
        }
    }

    private static int getDepth(ThreadLocal<Integer> counter) {
        Integer value = counter.get();
        return value != null ? value : 0;
    }
}
