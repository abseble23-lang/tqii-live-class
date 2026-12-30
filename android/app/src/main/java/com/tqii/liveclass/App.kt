package com.tqii.liveclass

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object Config {
    // TQII website database (talimul-quran / sky-school)
    const val SUPABASE_URL = "https://zbyzvzutudyxhecuytzo.supabase.co"
    const val SUPABASE_KEY = "sb_publishable_QzqTmCc_h8aUoXh_Eb2RdA_AnqQ--0i"
    const val TEACHER_DOMAIN = "teachers.talimulquraninstitute.vercel.app"
    const val STUDENT_DOMAIN = "students.talimulquraninstitute.vercel.app"
    const val CALL_CHANNEL = "live_call"
    const val RING_CHANNEL = "incoming_call_v2"
    const val ALARM_CHANNEL = "class_alarm"
    const val MSG_CHANNEL = "chat_messages"
}

class App : Application() {
    companion object { @Volatile var foreground = false; private var started = 0 }

    override fun onCreate() {
        super.onCreate()
        Fall.init(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: android.app.Activity) { started++; foreground = started > 0 }
            override fun onActivityStopped(a: android.app.Activity) { started--; foreground = started > 0 }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        Api.init(this)
        Site.init(this)
        L.init(this)
        ClassAlarm.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(Config.CALL_CHANNEL, "Live class", NotificationManager.IMPORTANCE_LOW))
        val ring = NotificationChannel(Config.RING_CHANNEL, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
            // Ringer plays the phone's ringtone and vibrates
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(ring)
        // AlarmSound plays and vibrates by itself
        if (!BuildConfig.IS_ADMIN) nm.createNotificationChannel(NotificationChannel(Config.ALARM_CHANNEL, "Class alarm", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false); lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        })
        nm.deleteNotificationChannel("incoming_call_v1")
        nm.createNotificationChannel(NotificationChannel(Config.MSG_CHANNEL, "Chat messages", NotificationManager.IMPORTANCE_HIGH))
        Push.init(this)
    }
}

/** Text in the chosen language, written where it is used. */
fun tr(bn: String, en: String): String = if (L.lang == "bn") bn else en

/** A number in Bangla or English digits. */
fun num(n: Any?): String {
    val s = when (n) { null -> "—"; is Double -> if (n == Math.floor(n)) n.toLong().toString() else String.format(java.util.Locale.US, "%.1f", n); else -> n.toString() }
    return if (L.lang == "bn") s.map { c -> if (c in '0'..'9') "০১২৩৪৫৬৭৮৯"[c - '0'] else c }.joinToString("") else s
}

/** Simple bilingual strings (Bangla / English). */
object L {
    var lang by mutableStateOf("bn")
        private set
    private lateinit var appCtx: Context

    fun init(ctx: Context) {
        appCtx = ctx
        lang = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("lang", "bn") ?: "bn"
    }

    fun set(l: String) {
        lang = l
        appCtx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("lang", l).apply()
    }

    fun t(key: String): String = (if (lang == "bn") bn[key] else en[key]) ?: key

    private val bn = mapOf(
        "app" to "TQII লাইভ ক্লাস",
        "username" to "ইউজার আইডি",
        "password" to "পাসওয়ার্ড",
        "login" to "লগইন",
        "logout" to "লগআউট",
        "wrongLogin" to "ইউজার আইডি বা পাসওয়ার্ড ভুল",
        "netError" to "ইন্টারনেট সংযোগ পরীক্ষা করুন",
        "adminUseWeb" to "অ্যাডমিন অ্যাকাউন্ট দিয়ে অ্যাডমিন প্যানেল ব্যবহার করুন",
        "disabled" to "আপনার অ্যাকাউন্ট বন্ধ আছে",
        "hello" to "আসসালামু আলাইকুম",
        "myClasses" to "আমার ক্লাস",
        "noClasses" to "এখনো কোনো ক্লাস নেই",
        "teacher" to "শিক্ষক",
        "student" to "ছাত্র",
        "students" to "ছাত্র-ছাত্রী",
        "live" to "লাইভ",
        "scheduled" to "নির্ধারিত",
        "ended" to "শেষ",
        "startClass" to "ক্লাস শুরু করুন",
        "join" to "ক্লাসে যোগ দিন",
        "rejoin" to "আবার যোগ দিন",
        "waiting" to "শিক্ষক এখনো ক্লাস শুরু করেননি",
        "chat" to "চ্যাট",
        "typeMessage" to "মেসেজ লিখুন...",
        "noMessages" to "এখনো কোনো মেসেজ নেই",
        "minutes" to "মিনিট",
        "refresh" to "রিফ্রেশ",
        "mic" to "মাইক",
        "camera" to "ক্যামেরা",
        "flip" to "ক্যামেরা ঘোরান",
        "share" to "স্ক্রিন শেয়ার",
        "stopShare" to "শেয়ার বন্ধ",
        "background" to "ব্যাকগ্রাউন্ড",
        "leave" to "বের হন",
        "endClass" to "ক্লাস শেষ করুন",
        "endForAll" to "সবার জন্য ক্লাস শেষ করবেন?",
        "yes" to "হ্যাঁ",
        "no" to "না",
        "connecting" to "সংযোগ হচ্ছে...",
        "waitingOthers" to "অন্যদের জন্য অপেক্ষা করা হচ্ছে",
        "classEnded" to "ক্লাস শেষ হয়েছে",
        "you" to "আপনি",
        "sharingScreen" to "স্ক্রিন শেয়ার করছেন",
        "bgNone" to "কোনোটি না",
        "bgBlur" to "ঝাপসা",
        "bgOffice" to "অফিস",
        "bgLibrary" to "লাইব্রেরি",
        "bgStudio" to "স্টুডিও",
        "bgBoard" to "বোর্ড",
        "permsNeeded" to "ক্লাসের জন্য ক্যামেরা ও মাইক্রোফোনের অনুমতি দরকার",
        "close" to "বন্ধ",
        "send" to "পাঠান",
        "today" to "আজ",
        "reconnecting" to "পুনরায় সংযোগ হচ্ছে...",
        "updateTitle" to "নতুন আপডেট এসেছে",
        "updateMsg" to "অ্যাপের নতুন ভার্সন পাওয়া গেছে। এখনই আপডেট করুন।",
        "updateNow" to "আপডেট করুন",
        "later" to "পরে",
        "downloading" to "ডাউনলোড হচ্ছে",
        "allowInstall" to "আপডেট ইনস্টলের অনুমতি চালু করে এই অ্যাপে ফিরে আসুন, আপডেট নিজেই শুরু হবে",
        "updateFailed" to "আপডেট ডাউনলোড হয়নি, আবার চেষ্টা করুন",
        "connFailed" to "সংযোগ করা যাচ্ছে না",
        "speaker" to "স্পিকার",
        "more" to "আরো",
        "joined" to "জন যুক্ত",
        "notAdmin" to "এই অ্যাকাউন্টটি অ্যাডমিন নয়",
        "tagline" to "কুরআন শিক্ষার লাইভ ক্লাসরুম",
        "adminTagline" to "প্রতিষ্ঠান পরিচালনা প্যানেল",
        "welcomeBack" to "স্বাগতম",
        "loginHint" to "প্রতিষ্ঠান থেকে দেওয়া আইডি ও পাসওয়ার্ড দিন",
        "upcoming" to "আসন্ন",
        "liveNow" to "এখন লাইভ",
        "dashboard" to "ড্যাশবোর্ড",
        "classes" to "ক্লাস",
        "teachers" to "শিক্ষক",
        "admins" to "অ্যাডমিন",
        "settings" to "সেটিংস",
        "manage" to "পরিচালনা",
        "openInBrowser" to "ব্রাউজারে খুলুন",
        "noAppForLink" to "এই লিংক খোলার মতো অ্যাপ ফোনে নেই",
        "downloadInBrowser" to "এই ফাইলটি অ্যাপ থেকে নামানো যাচ্ছে না। উপরের বোতাম দিয়ে ব্রাউজারে খুলে নামান।",
        "downloading" to "ডাউনলোড শুরু হয়েছে",
        "panelOffline" to "প্যানেল খোলা যাচ্ছে না",
        "panelOfflineHint" to "ইন্টারনেট সংযোগ দেখে আবার চেষ্টা করুন।",
        "tryAgain" to "আবার চেষ্টা করুন",
        "all" to "সব",
        "todayClasses" to "আজকের ক্লাস",
        "totalTeachers" to "মোট শিক্ষক",
        "totalStudents" to "মোট ছাত্র",
        "newClass" to "নতুন ক্লাস",
        "editClass" to "ক্লাস এডিট",
        "newTeacher" to "নতুন শিক্ষক",
        "newStudent" to "নতুন ছাত্র",
        "newAdmin" to "নতুন অ্যাডমিন",
        "name" to "নাম",
        "phone" to "ফোন",
        "title" to "ক্লাসের নাম",
        "subject" to "বিষয়",
        "selectTeacher" to "শিক্ষক বাছুন",
        "date" to "তারিখ",
        "time" to "সময়",
        "duration" to "সময়কাল",
        "studentsMax" to "ছাত্র বাছুন (সর্বোচ্চ ৩ জন)",
        "save" to "সেভ করুন",
        "cancel" to "বাতিল",
        "edit" to "এডিট",
        "delete" to "মুছুন",
        "confirmDelete" to "নিশ্চিতভাবে মুছে ফেলবেন?",
        "resetPw" to "পাসওয়ার্ড রিসেট",
        "newPw" to "নতুন পাসওয়ার্ড (কমপক্ষে ৬ অক্ষর)",
        "changePw" to "আমার পাসওয়ার্ড বদলান",
        "disable" to "বন্ধ করুন",
        "enable" to "চালু করুন",
        "active" to "সক্রিয়",
        "inactive" to "বন্ধ",
        "saved" to "সেভ হয়েছে",
        "search" to "খুঁজুন...",
        "language" to "ভাষা",
        "version" to "ভার্সন",
        "userHint" to "ছোট হাতের ইংরেজি অক্ষর, সংখ্যা, _ বা . (৩-৩০ অক্ষর)",
        "max3" to "সর্বোচ্চ ৩ জন ছাত্র বাছাই করা যাবে",
        "needTitle" to "ক্লাসের নাম দিন",
        "needTeacher" to "একজন শিক্ষক বাছুন",
        "err_username_taken" to "এই ইউজার আইডি আগে থেকেই আছে",
        "err_invalid_username" to "ইউজার আইডি সঠিক নয়",
        "err_weak_password" to "পাসওয়ার্ড কমপক্ষে ৬ অক্ষরের হতে হবে",
        "err_name_required" to "নাম দিন",
        "err_cannot_change_self" to "নিজের অ্যাকাউন্ট বন্ধ/মুছা যাবে না",
        "noTeachersYet" to "আগে শিক্ষক যোগ করুন",
        "people" to "জন",
        "classChat" to "ক্লাস চ্যাট",
        "none" to "কিছু নেই",
        "loginId" to "মোবাইল নম্বর",
        "loginIdAdmin" to "ইমেইল বা মোবাইল নম্বর",
        "myStudents" to "আমার ছাত্র-ছাত্রী",
        "myTeacher" to "আমার শিক্ষক",
        "call" to "কল",
        "calls" to "কল ইতিহাস",
        "todayAt" to "আজ ক্লাস",
        "classDays" to "ক্লাসের দিন",
        "incomingCall" to "লাইভ ক্লাসের কল আসছে",
        "accept" to "ধরুন",
        "decline" to "কেটে দিন",
        "ringing" to "রিং হচ্ছে...",
        "calling" to "কল করা হচ্ছে...",
        "missed" to "মিসড কল",
        "declined" to "কল কেটে দেওয়া হয়েছে",
        "cancelled" to "বাতিল",
        "noAnswer" to "কেউ ধরেনি",
        "callFull" to "এই ক্লাসে ইতিমধ্যে ৪ জন আছেন",
        "notLinked" to "আপনার অ্যাকাউন্ট এখনো কোনো শিক্ষক বা ছাত্রের সাথে যুক্ত নয়। অফিসে যোগাযোগ করুন।",
        "attach" to "ফাইল",
        "photo" to "ছবি",
        "document" to "ফাইল/PDF",
        "uploading" to "পাঠানো হচ্ছে...",
        "open" to "খুলুন",
        "fileTooBig" to "ফাইল ২৫ MB-এর বেশি হতে পারবে না",
        "minutesShort" to "মি.",
        "liveClasses" to "লাইভ ক্লাস",
        "joinNow" to "ঢুকুন",
        "studentLogins" to "ছাত্রের লগইন",
        "createLogin" to "লগইন তৈরি",
        "updateLogin" to "পাসওয়ার্ড বদলান",
        "hasLogin" to "লগইন আছে",
        "noLogin" to "লগইন নেই",
        "access" to "ঢোকার অনুমতি",
        "accessHint" to "যাদের অনুমতি দেবেন তারা যেকোনো লাইভ ক্লাসে ঢুকতে পারবেন",
        "attendance" to "উপস্থিতি",
        "reported" to "রিপোর্ট হয়েছে",
        "inCall" to "জন কলে",
        "noTeacher" to "শিক্ষক নেই",
        "err_invalid_phone" to "সঠিক মোবাইল নম্বর দিন",
        "err_phone_taken" to "এই নম্বরে আগে থেকেই লগইন আছে",
        "allowNotif" to "কল আসলে রিং বাজার জন্য নোটিফিকেশনের অনুমতি দিন",
        "allowFullScreen" to "লক স্ক্রিনে কল দেখানোর অনুমতি দিন",
        "settingsBtn" to "সেটিংস খুলুন",
        "teacherLabel" to "শিক্ষক",
        "classTime" to "ক্লাসের সময়"
    )

    private val en = mapOf(
        "app" to "TQII Live Class",
        "username" to "User ID",
        "password" to "Password",
        "login" to "Log in",
        "logout" to "Log out",
        "wrongLogin" to "Wrong user ID or password",
        "netError" to "Check your internet connection",
        "adminUseWeb" to "Admin accounts should use the admin panel",
        "disabled" to "Your account is disabled",
        "hello" to "Welcome",
        "myClasses" to "My classes",
        "noClasses" to "No classes yet",
        "teacher" to "Teacher",
        "student" to "Student",
        "students" to "Students",
        "live" to "Live",
        "scheduled" to "Scheduled",
        "ended" to "Ended",
        "startClass" to "Start class",
        "join" to "Join class",
        "rejoin" to "Rejoin",
        "waiting" to "The teacher hasn't started yet",
        "chat" to "Chat",
        "typeMessage" to "Type a message...",
        "noMessages" to "No messages yet",
        "minutes" to "min",
        "refresh" to "Refresh",
        "mic" to "Mic",
        "camera" to "Camera",
        "flip" to "Flip camera",
        "share" to "Share screen",
        "stopShare" to "Stop sharing",
        "background" to "Background",
        "leave" to "Leave",
        "endClass" to "End class",
        "endForAll" to "End the class for everyone?",
        "yes" to "Yes",
        "no" to "No",
        "connecting" to "Connecting...",
        "waitingOthers" to "Waiting for others to join",
        "classEnded" to "The class has ended",
        "you" to "You",
        "sharingScreen" to "You are sharing your screen",
        "bgNone" to "None",
        "bgBlur" to "Blur",
        "bgOffice" to "Office",
        "bgLibrary" to "Library",
        "bgStudio" to "Studio",
        "bgBoard" to "Board",
        "permsNeeded" to "Camera and microphone permission is needed for class",
        "close" to "Close",
        "send" to "Send",
        "today" to "Today",
        "reconnecting" to "Reconnecting...",
        "updateTitle" to "Update available",
        "updateMsg" to "A new version of the app is available. Update now.",
        "updateNow" to "Update",
        "later" to "Later",
        "downloading" to "Downloading",
        "allowInstall" to "Allow installing updates and come back here, the update then starts by itself",
        "updateFailed" to "Update download failed, try again",
        "connFailed" to "Can't connect",
        "speaker" to "Speaker",
        "more" to "More",
        "joined" to "joined",
        "notAdmin" to "This account is not an admin",
        "tagline" to "Live Quran classroom",
        "adminTagline" to "Institute management",
        "welcomeBack" to "Welcome",
        "loginHint" to "Use the ID and password from your institute",
        "upcoming" to "Upcoming",
        "liveNow" to "Live now",
        "dashboard" to "Dashboard",
        "classes" to "Classes",
        "teachers" to "Teachers",
        "admins" to "Admins",
        "settings" to "Settings",
        "manage" to "Manage",
        "openInBrowser" to "Open in browser",
        "noAppForLink" to "No app on this phone can open this link",
        "downloadInBrowser" to "This file can't be downloaded in the app. Open the page in the browser with the button above.",
        "downloading" to "Download started",
        "panelOffline" to "Can't open the panel",
        "panelOfflineHint" to "Check the internet connection and try again.",
        "tryAgain" to "Try again",
        "all" to "All",
        "todayClasses" to "Today's classes",
        "totalTeachers" to "Teachers",
        "totalStudents" to "Students",
        "newClass" to "New class",
        "editClass" to "Edit class",
        "newTeacher" to "New teacher",
        "newStudent" to "New student",
        "newAdmin" to "New admin",
        "name" to "Name",
        "phone" to "Phone",
        "title" to "Class title",
        "subject" to "Subject",
        "selectTeacher" to "Select teacher",
        "date" to "Date",
        "time" to "Time",
        "duration" to "Duration",
        "studentsMax" to "Select students (max 3)",
        "save" to "Save",
        "cancel" to "Cancel",
        "edit" to "Edit",
        "delete" to "Delete",
        "confirmDelete" to "Delete this for sure?",
        "resetPw" to "Reset password",
        "newPw" to "New password (min 6 characters)",
        "changePw" to "Change my password",
        "disable" to "Disable",
        "enable" to "Enable",
        "active" to "Active",
        "inactive" to "Disabled",
        "saved" to "Saved",
        "search" to "Search...",
        "language" to "Language",
        "version" to "Version",
        "userHint" to "lowercase letters, numbers, _ or . (3-30 chars)",
        "max3" to "You can select at most 3 students",
        "needTitle" to "Enter a class title",
        "needTeacher" to "Select a teacher",
        "err_username_taken" to "This user ID already exists",
        "err_invalid_username" to "Invalid user ID",
        "err_weak_password" to "Password must be at least 6 characters",
        "err_name_required" to "Name is required",
        "err_cannot_change_self" to "You can't disable/delete your own account",
        "noTeachersYet" to "Add a teacher first",
        "people" to "people",
        "classChat" to "Class chat",
        "none" to "Nothing here",
        "loginId" to "Mobile number",
        "loginIdAdmin" to "Email or mobile number",
        "myStudents" to "My students",
        "myTeacher" to "My teacher",
        "call" to "Call",
        "calls" to "Call history",
        "todayAt" to "Class today",
        "classDays" to "Class days",
        "incomingCall" to "Incoming live class call",
        "accept" to "Accept",
        "decline" to "Decline",
        "ringing" to "Ringing...",
        "calling" to "Calling...",
        "missed" to "Missed call",
        "declined" to "Call declined",
        "cancelled" to "Cancelled",
        "noAnswer" to "No answer",
        "callFull" to "This class already has 4 people",
        "notLinked" to "Your account isn't linked to a teacher or student yet. Please contact the office.",
        "attach" to "File",
        "photo" to "Photo",
        "document" to "File/PDF",
        "uploading" to "Sending...",
        "open" to "Open",
        "fileTooBig" to "File must be 25 MB or smaller",
        "minutesShort" to "min",
        "liveClasses" to "Live classes",
        "joinNow" to "Join",
        "studentLogins" to "Student logins",
        "createLogin" to "Create login",
        "updateLogin" to "Change password",
        "hasLogin" to "Has login",
        "noLogin" to "No login",
        "access" to "Join access",
        "accessHint" to "People you allow can join any live class",
        "attendance" to "Attendance",
        "reported" to "Reported",
        "inCall" to "in call",
        "noTeacher" to "No teacher",
        "err_invalid_phone" to "Enter a valid mobile number",
        "err_phone_taken" to "This number already has a login",
        "allowNotif" to "Allow notifications so calls can ring",
        "allowFullScreen" to "Allow showing calls on the lock screen",
        "settingsBtn" to "Open settings",
        "teacherLabel" to "Teacher",
        "classTime" to "Class time"
    )
}
