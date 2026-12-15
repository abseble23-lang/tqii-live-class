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
    const val MAX_PEOPLE = 6
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        L.init(this)
        Api.init(this)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(Config.CALL_CHANNEL, "Meeting", NotificationManager.IMPORTANCE_LOW))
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
        "app" to "আলাপন",
        "tagline" to "নিরাপদ ব্যক্তিগত মিটিং",
        "joinMeeting" to "মিটিংয়ে যোগ দিন",
        "meetingNo" to "মিটিং নাম্বার",
        "password" to "পাসওয়ার্ড",
        "yourName" to "আপনার নাম",
        "joinVideo" to "ভিডিও কলে যোগ দিন",
        "joinAudio" to "অডিও কলে যোগ দিন",
        "hostLogin" to "হোস্ট লগইন",
        "hostArea" to "হোস্ট প্যানেল",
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
        "hosts" to "হোস্ট",
        "manageHosts" to "হোস্ট ব্যবস্থাপনা",
        "hostsHint" to "যাদের হোস্ট বানাবেন তারা নিজেরা মিটিং তৈরি করতে পারবেন",
        "addHost" to "নতুন হোস্ট",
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
        "app" to "Alapon",
        "tagline" to "Secure private meetings",
        "joinMeeting" to "Join a meeting",
        "meetingNo" to "Meeting number",
        "password" to "Password",
        "yourName" to "Your name",
        "joinVideo" to "Join with video",
        "joinAudio" to "Join audio only",
        "hostLogin" to "Host login",
        "hostArea" to "Host panel",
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
        "hosts" to "Hosts",
        "manageHosts" to "Manage hosts",
        "hostsHint" to "Hosts can create their own meetings",
        "addHost" to "New host",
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
