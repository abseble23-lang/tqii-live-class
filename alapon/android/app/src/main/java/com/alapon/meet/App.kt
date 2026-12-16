package com.alapon.meet

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.UUID

object Config {
    const val SUPABASE_URL = "https://zbyzvzutudyxhecuytzo.supabase.co"
    const val SUPABASE_KEY = "sb_publishable_QzqTmCc_h8aUoXh_Eb2RdA_AnqQ--0i"
    const val FUNCTION_URL = "$SUPABASE_URL/functions/v1/alapon"
    const val DOWNLOAD_URL = "$FUNCTION_URL?download"
    const val CALL_CHANNEL = "alapon_call"
    const val RING_CHANNEL = "alapon_ring_v1"
    const val MISSED_CHANNEL = "alapon_missed"
    const val READY_CHANNEL = "alapon_ready"
    const val MAX_PEOPLE = 6
}

class App : Application() {
    companion object { @Volatile var foreground = false; private var started = 0 }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: android.app.Activity) { started++; foreground = started > 0 }
            override fun onActivityStopped(a: android.app.Activity) { started--; foreground = started > 0 }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        Prefs.init(this)
        L.init(this)
        Api.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(Config.CALL_CHANNEL, "Meeting", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(Config.RING_CHANNEL, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE),
                android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 600, 800, 600)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        })
        nm.createNotificationChannel(NotificationChannel(Config.MISSED_CHANNEL, "Missed calls", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(Config.READY_CHANNEL, "Ready for calls", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        Push.init(this)
        Push.register()
        StandbyService.start(this)
    }
}

/** Small saved settings: this phone's id, host login, last used name. */
object Prefs {
    private lateinit var ctx: Context
    private val sp get() = ctx.getSharedPreferences("alapon", Context.MODE_PRIVATE)

    fun init(c: Context) { ctx = c.applicationContext }

    val deviceId: String
        get() = sp.getString("device", null) ?: UUID.randomUUID().toString().also { sp.edit().putString("device", it).apply() }

    var hostToken: String?
        get() = sp.getString("host_token", null)
        set(v) { sp.edit().putString("host_token", v).apply() }

    var myName: String
        get() = sp.getString("name", "") ?: ""
        set(v) { sp.edit().putString("name", v).apply() }

    /** this member's private realtime inbox (calls ring through it while the app runs) */
    var inbox: String
        get() = sp.getString("inbox", "") ?: ""
        set(v) { sp.edit().putString("inbox", v).apply() }

    /** keep the "ready for calls" connection running */
    var standby: Boolean
        get() = sp.getBoolean("standby", true)
        set(v) { sp.edit().putBoolean("standby", v).apply() }

    /** the member went through the phone setup (autostart etc.) */
    var setupDone: Boolean
        get() = sp.getBoolean("setup_done", false)
        set(v) { sp.edit().putBoolean("setup_done", v).apply() }

    var lastCode: String
        get() = sp.getString("last_code", "") ?: ""
        set(v) { sp.edit().putString("last_code", v).apply() }
}

/** Bangla / English strings. */
object L {
    var lang by mutableStateOf("bn")
        private set
    private lateinit var appCtx: Context

    fun init(ctx: Context) {
        appCtx = ctx
        lang = ctx.getSharedPreferences("alapon", Context.MODE_PRIVATE).getString("lang", "bn") ?: "bn"
    }

    fun set(l: String) {
        lang = l
        appCtx.getSharedPreferences("alapon", Context.MODE_PRIVATE).edit().putString("lang", l).apply()
    }

    fun t(key: String): String = (if (lang == "bn") bn[key] else en[key]) ?: en[key] ?: key

    private val bn = mapOf(
        "readyForCalls" to "কল পেতে প্রস্তুত",
        "updateHow" to "‘আপডেট করুন’ চাপলে নতুন ফাইল নামবে। নামা শেষ হলে ফাইলটা খুলে ইনস্টল করুন, আপনার লগইন ও তথ্য ঠিক থাকবে।",
        "standbyTitle" to "কল পেতে সবসময় প্রস্তুত থাকুন",
        "standbyHint" to "চালু থাকলে কেউ কল দিলে সাথে সাথে রিং বাজবে। নোটিফিকেশন বারে ছোট একটা চিহ্ন থাকবে।",
        "setupTitle" to "কল ঠিকমতো পেতে ৩টি কাজ করুন",
        "setupStep1" to "নোটিফিকেশন ও পুরো স্ক্রিনে কল দেখানোর অনুমতি",
        "setupStep2" to "অটোস্টার্ট চালু করুন (Xiaomi, Oppo, Vivo, Honor ফোনে জরুরি)",
        "setupStep3" to "ব্যাটারি: তালিকায় আলাপন বেছে \"No restrictions / Don't optimize\" দিন",
        "setupStep4" to "লক স্ক্রিনে দেখানো ও পপ-আপ উইন্ডোর অনুমতি দিন",
        "openSettings" to "খুলুন",
        "done" to "হয়ে গেছে",
        "ok" to "ঠিক আছে",
        "setupTip" to "পরামর্শ: সাম্প্রতিক অ্যাপের তালিকা থেকে আলাপনকে লক (🔒) করে রাখুন, সোয়াইপ করে বন্ধ করবেন না।",
        "joiningCall" to "কলে যুক্ত হচ্ছে…",
        "calls" to "কল",
        "meetings" to "মিটিং",
        "incomingVideo" to "ভিডিও কল আসছে",
        "incomingAudio" to "অডিও কল আসছে",
        "groupCall" to "গ্রুপ কল",
        "accept" to "ধরুন",
        "decline" to "কেটে দিন",
        "ringing" to "রিং হচ্ছে…",
        "calling" to "কল করা হচ্ছে…",
        "declined" to "কল কেটে দেওয়া হয়েছে",
        "noAnswer" to "কেউ কল ধরেননি",
        "callEnded" to "কল শেষ হয়েছে",
        "call_over" to "কলটি আর চালু নেই",
        "missedCall" to "মিসড কল",
        "noMembers" to "এখনো কোনো সদস্য নেই। অ্যাডমিন সদস্য যোগ করলে এখানে দেখাবে।",
        "noCalls" to "এখনো কোনো কল হয়নি",
        "addPeople" to "যোগ করুন",
        "addToCall" to "কলে যোগ করুন",
        "invited" to "রিং পাঠানো হয়েছে",
        "outgoingCall" to "আউটগোয়িং",
        "incomingCallLog" to "ইনকামিং",
        "cancelled" to "বাতিল",
        "searchMembers" to "সদস্য খুঁজুন",
        "ringSetup" to "কল এলে রিং ঠিকমতো বাজার জন্য",
        "ringSetupHint" to "নোটিফিকেশন ও পুরো স্ক্রিনে কল দেখানোর অনুমতি দিন, আর ব্যাটারি সেভার থেকে আলাপনকে বাদ দিন।",
        "allow" to "অনুমতি দিন",
        "battery" to "ব্যাটারি সেটিং",
        "joinWithCode" to "নাম্বার দিয়ে মিটিংয়ে যোগ দিন",
        "group" to "গ্রুপ",
        "startGroup" to "গ্রুপ কল",
        "selectMembers" to "যাদের কল করবেন বেছে নিন (সর্বোচ্চ ৫ জন)",
        "app" to "আলাপন",
        "tagline" to "নিরাপদ ব্যক্তিগত মিটিং",
        "joinMeeting" to "মিটিংয়ে যোগ দিন",
        "meetingNo" to "মিটিং নাম্বার",
        "password" to "পাসওয়ার্ড",
        "yourName" to "আপনার নাম",
        "joinVideo" to "ভিডিও কলে যোগ দিন",
        "joinAudio" to "অডিও কলে যোগ দিন",
        "hostLogin" to "সদস্য লগইন",
        "hostArea" to "আমার মিটিং",
        "loginId" to "লগইন আইডি / মোবাইল",
        "login" to "লগইন",
        "logout" to "লগআউট",
        "bad_login" to "লগইন আইডি বা পাসওয়ার্ড ভুল",
        "bad_code" to "মিটিং নাম্বার বা পাসওয়ার্ড ভুল",
        "ended" to "এই মিটিং শেষ হয়ে গেছে",
        "locked" to "হোস্ট মিটিংটি লক করেছেন, এখন কেউ ঢুকতে পারবে না",
        "full" to "মিটিং পূর্ণ, সর্বোচ্চ ৬ জন থাকতে পারেন",
        "kicked" to "হোস্ট আপনাকে এই মিটিং থেকে বের করে দিয়েছেন",
        "too_many" to "অনেকবার ভুল চেষ্টা হয়েছে, ১৫ মিনিট পর আবার চেষ্টা করুন",
        "name" to "আপনার নাম লিখুন",
        "network" to "ইন্টারনেট সংযোগ পাওয়া যাচ্ছে না",
        "error" to "সমস্যা হয়েছে, আবার চেষ্টা করুন",
        "myMeetings" to "আমার মিটিং",
        "allMeetings" to "সব মিটিং",
        "newMeeting" to "নতুন মিটিং",
        "title" to "মিটিংয়ের নাম",
        "titleHint" to "যেমন: পারিবারিক আলোচনা",
        "passwordOptional" to "পাসওয়ার্ড (খালি রাখলে নিজে থেকে তৈরি হবে)",
        "create" to "তৈরি করুন",
        "start" to "শুরু করুন",
        "share" to "শেয়ার",
        "copy" to "কপি",
        "copied" to "কপি হয়েছে",
        "edit" to "পরিবর্তন",
        "delete" to "মুছুন",
        "deleteMeeting" to "মিটিংটি মুছে ফেলবেন?",
        "save" to "সংরক্ষণ",
        "cancel" to "বাতিল",
        "yes" to "হ্যাঁ",
        "no" to "না",
        "open" to "চালু",
        "endedLabel" to "শেষ",
        "lockedLabel" to "লক",
        "online" to "জন এখন আছেন",
        "noMeetings" to "এখনো কোনো মিটিং নেই। নতুন মিটিং তৈরি করুন।",
        "hosts" to "সদস্য",
        "manageHosts" to "সদস্য ব্যবস্থাপনা",
        "hostsHint" to "সদস্যরা একে অপরকে কল করতে ও মিটিং তৈরি করতে পারবেন",
        "addHost" to "নতুন সদস্য",
        "fullName" to "নাম",
        "newPassword" to "নতুন পাসওয়ার্ড (কমপক্ষে ৬ অক্ষর)",
        "keepPassword" to "পাসওয়ার্ড (খালি রাখলে আগেরটাই থাকবে)",
        "active" to "সক্রিয়",
        "inactive" to "বন্ধ",
        "admin" to "অ্যাডমিন",
        "login_taken" to "এই লগইন আইডি আগে থেকেই আছে",
        "short_password" to "পাসওয়ার্ড কমপক্ষে ৬ অক্ষরের হতে হবে",
        "missing" to "নাম ও লগইন আইডি দিন",
        "changePassword" to "পাসওয়ার্ড বদলান",
        "oldPassword" to "বর্তমান পাসওয়ার্ড",
        "bad_password" to "বর্তমান পাসওয়ার্ড ভুল",
        "saved" to "সংরক্ষণ হয়েছে",
        "settings" to "সেটিংস",
        "language" to "ভাষা",
        "shareApp" to "অ্যাপ শেয়ার করুন",
        "shareAppText" to "আলাপন অ্যাপ ডাউনলোড করুন:",
        "inviteText" to "আলাপন মিটিংয়ে আমন্ত্রণ",
        "inviteHow" to "আলাপন অ্যাপ খুলে মিটিং নাম্বার ও পাসওয়ার্ড দিয়ে যোগ দিন।",
        "noApp" to "অ্যাপ না থাকলে ডাউনলোড করুন:",
        "update" to "নতুন আপডেট এসেছে",
        "updateNow" to "আপডেট করুন",
        "downloading" to "ডাউনলোড হচ্ছে",
        "later" to "পরে",
        "permsNeeded" to "মিটিংয়ের জন্য মাইক্রোফোন ও ক্যামেরার অনুমতি দরকার",
        // call
        "connecting" to "সংযোগ হচ্ছে…",
        "connFailed" to "সংযোগ হয়নি",
        "waitingOthers" to "অন্যদের জন্য অপেক্ষা",
        "joined" to "জন",
        "you" to "আপনি",
        "host" to "হোস্ট",
        "mic" to "মাইক",
        "camera" to "ক্যামেরা",
        "shareScreen" to "স্ক্রিন",
        "stopShare" to "থামান",
        "chat" to "চ্যাট",
        "people" to "সদস্য",
        "more" to "আরও",
        "leave" to "বের হন",
        "endMeeting" to "সবার জন্য শেষ",
        "endForAll" to "আপনি হোস্ট। শুধু নিজে বের হবেন, নাকি সবার জন্য মিটিং শেষ করবেন?",
        "leaveQ" to "মিটিং থেকে বের হবেন?",
        "meetingEnded" to "মিটিং শেষ হয়েছে",
        "removed" to "আপনাকে মিটিং থেকে বের করা হয়েছে",
        "sharingScreen" to "আপনি স্ক্রিন শেয়ার করছেন",
        "flip" to "ক্যামেরা ঘোরান",
        "speaker" to "স্পিকার",
        "background" to "ব্যাকগ্রাউন্ড",
        "bgNone" to "নেই", "bgBlur" to "ঝাপসা", "bgOffice" to "অফিস", "bgLibrary" to "লাইব্রেরি", "bgStudio" to "স্টুডিও", "bgBoard" to "বোর্ড",
        "noMessages" to "এখনো কোনো মেসেজ নেই",
        "typeMessage" to "মেসেজ লিখুন…",
        "uploading" to "ফাইল পাঠানো হচ্ছে…",
        "tooBig" to "ফাইল ৩০ MB-এর বেশি হতে পারবে না",
        "remove" to "বের করে দিন",
        "removeQ" to "কে মিটিং থেকে বের করে দেবেন?",
        "askMute" to "মাইক বন্ধ করুন",
        "mutedByHost" to "হোস্ট আপনার মাইক বন্ধ করেছেন",
        "lockMeeting" to "মিটিং লক করুন",
        "unlockMeeting" to "লক খুলুন",
        "lockedNow" to "মিটিং লক হয়েছে, নতুন কেউ ঢুকতে পারবে না",
        "unlockedNow" to "মিটিংয়ের লক খোলা হয়েছে",
        "meetingInfo" to "মিটিংয়ের তথ্য",
        "raiseHand" to "হাত তুলুন",
        "lowerHand" to "হাত নামান",
        "handRaised" to "হাত তুলেছেন",
        "audioOnly" to "অডিও",
        "reconnecting" to "আবার সংযোগ হচ্ছে…",
        "joinedToast" to "যোগ দিয়েছেন",
        "leftToast" to "বের হয়ে গেছেন",
        "close" to "বন্ধ",
        "attach" to "ফাইল",
    )

    private val en = mapOf(
        "readyForCalls" to "Ready for calls",
        "updateHow" to "Tap Update to download the new file. When it finishes, open it to install; your login and data stay.",
        "standbyTitle" to "Always be ready for calls",
        "standbyHint" to "When on, calls ring instantly. A small icon stays in the notification bar.",
        "setupTitle" to "3 steps so calls always ring",
        "setupStep1" to "Allow notifications and full-screen calls",
        "setupStep2" to "Turn on Autostart (needed on Xiaomi, Oppo, Vivo, Honor)",
        "setupStep3" to "Exclude Alapon from battery saving",
        "setupStep4" to "Allow show on lock screen and pop-up windows",
        "openSettings" to "Open",
        "done" to "Done",
        "ok" to "OK",
        "setupTip" to "Tip: lock Alapon in the recent apps list instead of swiping it away.",
        "joiningCall" to "Joining the call…",
        "calls" to "Calls",
        "meetings" to "Meetings",
        "incomingVideo" to "Incoming video call",
        "incomingAudio" to "Incoming voice call",
        "groupCall" to "Group call",
        "accept" to "Answer",
        "decline" to "Decline",
        "ringing" to "Ringing…",
        "calling" to "Calling…",
        "declined" to "Call declined",
        "noAnswer" to "No answer",
        "callEnded" to "Call ended",
        "call_over" to "This call is no longer active",
        "missedCall" to "Missed call",
        "noMembers" to "No members yet. Members the admin adds appear here.",
        "noCalls" to "No calls yet",
        "addPeople" to "Add",
        "addToCall" to "Add to call",
        "invited" to "Ringing them now",
        "outgoingCall" to "Outgoing",
        "incomingCallLog" to "Incoming",
        "cancelled" to "Cancelled",
        "searchMembers" to "Search members",
        "ringSetup" to "So calls ring reliably",
        "ringSetupHint" to "Allow notifications and full-screen calls, and exclude Alapon from battery saving.",
        "allow" to "Allow",
        "battery" to "Battery setting",
        "joinWithCode" to "Join a meeting with its number",
        "group" to "Group",
        "startGroup" to "Group call",
        "selectMembers" to "Pick who to call (up to 5)",
        "app" to "Alapon",
        "tagline" to "Secure private meetings",
        "joinMeeting" to "Join a meeting",
        "meetingNo" to "Meeting number",
        "password" to "Password",
        "yourName" to "Your name",
        "joinVideo" to "Join with video",
        "joinAudio" to "Join audio only",
        "hostLogin" to "Member login",
        "hostArea" to "My meetings",
        "loginId" to "Login ID / mobile",
        "login" to "Log in",
        "logout" to "Log out",
        "bad_login" to "Wrong login ID or password",
        "bad_code" to "Wrong meeting number or password",
        "ended" to "This meeting has ended",
        "locked" to "The host has locked this meeting",
        "full" to "The meeting is full (6 people max)",
        "kicked" to "The host removed you from this meeting",
        "too_many" to "Too many wrong tries. Try again in 15 minutes",
        "name" to "Enter your name",
        "network" to "No internet connection",
        "error" to "Something went wrong, try again",
        "myMeetings" to "My meetings",
        "allMeetings" to "All meetings",
        "newMeeting" to "New meeting",
        "title" to "Meeting name",
        "titleHint" to "e.g. Family discussion",
        "passwordOptional" to "Password (leave empty to generate one)",
        "create" to "Create",
        "start" to "Start",
        "share" to "Share",
        "copy" to "Copy",
        "copied" to "Copied",
        "edit" to "Edit",
        "delete" to "Delete",
        "deleteMeeting" to "Delete this meeting?",
        "save" to "Save",
        "cancel" to "Cancel",
        "yes" to "Yes",
        "no" to "No",
        "open" to "Open",
        "endedLabel" to "Ended",
        "lockedLabel" to "Locked",
        "online" to "in the meeting now",
        "noMeetings" to "No meetings yet. Create a new one.",
        "hosts" to "Members",
        "manageHosts" to "Manage members",
        "hostsHint" to "Members can call each other and create meetings",
        "addHost" to "New member",
        "fullName" to "Name",
        "newPassword" to "New password (6+ characters)",
        "keepPassword" to "Password (leave empty to keep)",
        "active" to "Active",
        "inactive" to "Disabled",
        "admin" to "Admin",
        "login_taken" to "This login ID already exists",
        "short_password" to "Password must be at least 6 characters",
        "missing" to "Enter a name and login ID",
        "changePassword" to "Change password",
        "oldPassword" to "Current password",
        "bad_password" to "Current password is wrong",
        "saved" to "Saved",
        "settings" to "Settings",
        "language" to "Language",
        "shareApp" to "Share the app",
        "shareAppText" to "Download the Alapon app:",
        "inviteText" to "Invitation to an Alapon meeting",
        "inviteHow" to "Open the Alapon app and join with the meeting number and password.",
        "noApp" to "Don't have the app? Download:",
        "update" to "A new update is available",
        "updateNow" to "Update",
        "downloading" to "Downloading",
        "later" to "Later",
        "permsNeeded" to "Microphone and camera permission is needed for meetings",
        "connecting" to "Connecting…",
        "connFailed" to "Could not connect",
        "waitingOthers" to "Waiting for others",
        "joined" to "people",
        "you" to "You",
        "host" to "Host",
        "mic" to "Mic",
        "camera" to "Camera",
        "shareScreen" to "Screen",
        "stopShare" to "Stop",
        "chat" to "Chat",
        "people" to "People",
        "more" to "More",
        "leave" to "Leave",
        "endMeeting" to "End for all",
        "endForAll" to "You are the host. Leave yourself, or end the meeting for everyone?",
        "leaveQ" to "Leave the meeting?",
        "meetingEnded" to "The meeting has ended",
        "removed" to "You were removed from the meeting",
        "sharingScreen" to "You are sharing your screen",
        "flip" to "Flip camera",
        "speaker" to "Speaker",
        "background" to "Background",
        "bgNone" to "None", "bgBlur" to "Blur", "bgOffice" to "Office", "bgLibrary" to "Library", "bgStudio" to "Studio", "bgBoard" to "Board",
        "noMessages" to "No messages yet",
        "typeMessage" to "Type a message…",
        "uploading" to "Sending file…",
        "tooBig" to "Files can be at most 30 MB",
        "remove" to "Remove",
        "removeQ" to "Remove from the meeting?",
        "askMute" to "Mute",
        "mutedByHost" to "The host muted your microphone",
        "lockMeeting" to "Lock meeting",
        "unlockMeeting" to "Unlock",
        "lockedNow" to "Meeting locked: nobody new can join",
        "unlockedNow" to "Meeting unlocked",
        "meetingInfo" to "Meeting info",
        "raiseHand" to "Raise hand",
        "lowerHand" to "Lower hand",
        "handRaised" to "raised a hand",
        "audioOnly" to "Audio",
        "reconnecting" to "Reconnecting…",
        "joinedToast" to "joined",
        "leftToast" to "left",
        "close" to "Close",
        "attach" to "File",
    )
}
