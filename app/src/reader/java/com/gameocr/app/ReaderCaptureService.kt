package com.gameocr.app

import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.*
import android.widget.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale

class ReaderCaptureService : Service() {
    private val handler=Handler(Looper.getMainLooper())
    private lateinit var wm:WindowManager
    private val prefs by lazy { getSharedPreferences(PREFS_NAME,Context.MODE_PRIVATE) }
    private var projection:MediaProjection?=null
    private var display:android.hardware.display.VirtualDisplay?=null
    private var reader:ImageReader?=null
    private var bubble:TextView?=null
    private var panel:LinearLayout?=null
    private var textView:TextView?=null
    private var selection:SelectionView?=null
    private var panelAdded=false
    private var autoShield:FrameLayout?=null
    private var autoShieldAdded=false
    private var autoStopButton:Button?=null
    private var captureRetryCount=0
    private var armed=false
    private var busy=false
    private var mode=MODE_AREA
    private var fontSize=20f
    private var area:Rect?=null
    private var passage=""
    private var tts:TextToSpeech?=null
    private var ttsReady=false
    private var locale=Locale("id","ID")
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val timeout=Runnable {
        if(armed){
            armed=false;handler.removeCallbacks(retryFrame)
            if(mode==MODE_AUTO)autoError("Pengambilan layar belum berhasil. Coba lagi atau hentikan sesi.")
            else{showText("Pengambilan layar terlalu lama. Coba lagi.");restoreUi()}
        }
    }
    private val retryFrame:Runnable=object:Runnable{
        override fun run(){
            if(armed&&captureRetryCount<3){
                captureRetryCount++
                requestFreshFrame()
                handler.postDelayed(this,1800)
            }
        }
    }

    override fun onCreate(){
        super.onCreate(); wm=getSystemService(WINDOW_SERVICE) as WindowManager
        mode=prefs.getInt(PREF_MODE,MODE_AREA);fontSize=prefs.getInt(PREF_FONT_SIZE,20).toFloat().coerceIn(14f,38f)
        locale=if(prefs.getString(PREF_TTS_LANGUAGE,"id")=="en") Locale.US else Locale("id","ID")
        val engine=prefs.getString(PREF_TTS_ENGINE,"")?:""
        tts=if(engine.isBlank()) TextToSpeech(this){ready(it)} else TextToSpeech(this,{ready(it)},engine)
        tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
            override fun onStart(id:String?){}
            override fun onError(id:String?){if(id==AUTO_ID)handler.post{autoError("TTS gagal. Mode otomatis dijeda.")}}
            override fun onDone(id:String?){if(id==AUTO_ID)handler.post{advancePage()}}
        })
        if(Build.VERSION.SDK_INT>=26)(getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(NotificationChannel(CHANNEL,"Screen Story",NotificationManager.IMPORTANCE_LOW))
    }
    private fun ready(status:Int){ttsReady=status==TextToSpeech.SUCCESS;if(ttsReady){val r=tts?.setLanguage(locale)?:TextToSpeech.ERROR;if(r<0)handler.post{Toast.makeText(this,"Bahasa suara tidak tersedia.",Toast.LENGTH_LONG).show()}}}
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action==ACTION_STOP){stopSelf();return START_NOT_STICKY}
        if(projection!=null)return START_NOT_STICKY
        val code=intent?.getIntExtra(EXTRA_RESULT_CODE,0)?:0
        val data=if(Build.VERSION.SDK_INT>=33)intent?.getParcelableExtra(EXTRA_RESULT_DATA,Intent::class.java) else @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        if(code==0||data==null){stopSelf();return START_NOT_STICKY}
        try{
            val n=notification()
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION_ID,n,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(NOTIFICATION_ID,n)
            projection=(getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(code,data)
            projection?.registerCallback(object:MediaProjection.Callback(){override fun onStop(){stopSelf()}},handler)
            // Show the floating control as soon as overlay + projection permission are available.
            if(!showBubble())throw SecurityException("Izin tampil di atas aplikasi tidak tersedia.")
            prefs.edit().putBoolean(PREF_ACTIVE,true).apply()
            try{
                startCapture()
            }catch(e:Exception){
                Toast.makeText(this,"Floating aktif, tetapi perekaman layar gagal: ${e.message}",Toast.LENGTH_LONG).show()
                showText("Perekaman layar gagal dimulai. Periksa izin perekaman layar, lalu hentikan sesi melalui notifikasi dan mulai ulang.")
            }
        }catch(e:Exception){Toast.makeText(this,"Gagal memulai Screen Story: ${e.message}",Toast.LENGTH_LONG).show();stopSelf()}
        return START_NOT_STICKY
    }
    private fun startCapture(){
        val m=resources.displayMetrics;reader=makeReader(m.widthPixels,m.heightPixels)
        display=projection?.createVirtualDisplay("ScreenStory",m.widthPixels,m.heightPixels,m.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader?.surface,null,handler)
            ?:throw IllegalStateException("Virtual display tidak tersedia")
    }
    private fun makeReader(w:Int,h:Int)=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,2).also{it.setOnImageAvailableListener({src->
        val image=src.acquireLatestImage()?:return@setOnImageAvailableListener
        if(!armed){image.close();return@setOnImageAvailableListener}
        armed=false;handler.removeCallbacks(timeout);handler.removeCallbacks(retryFrame)
        autoStopButton?.visibility=View.VISIBLE
        val b=try{val p=image.planes[0];val pw=image.width+(p.rowStride-p.pixelStride*image.width)/p.pixelStride;val tmp=Bitmap.createBitmap(pw,image.height,Bitmap.Config.ARGB_8888);tmp.copyPixelsFromBuffer(p.buffer);Bitmap.createBitmap(tmp,0,0,image.width,image.height).also{tmp.recycle()}}catch(_:Exception){null}
        image.close();if(b==null){showText("Tidak dapat mengambil gambar layar.");restoreUi()}else recognize(b)
    },handler)}
    private fun showBubble():Boolean{
        if(bubble!=null)return true
        val b=TextView(this).apply{text="Aa";textSize=18f;typeface=Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER;setTextColor(Color.WHITE)
            background=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(0xFF355C7D.toInt());setStroke(dp(2),Color.WHITE)}}
        val p=WindowManager.LayoutParams(dp(56),dp(56),WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.START;x=dp(12);y=dp(160)}
        var sx=0f;var sy=0f;var ox=0;var oy=0;var moved=false
        b.setOnTouchListener{_,e->when(e.action){
            MotionEvent.ACTION_DOWN->{sx=e.rawX;sy=e.rawY;ox=p.x;oy=p.y;moved=false;true}
            MotionEvent.ACTION_MOVE->{val dx=(e.rawX-sx).toInt();val dy=(e.rawY-sy).toInt();if(kotlin.math.abs(dx)>dp(5)||kotlin.math.abs(dy)>dp(5))moved=true;if(moved){p.x=(ox+dx).coerceAtLeast(0);p.y=(oy+dy).coerceAtLeast(0);runCatching{wm.updateViewLayout(b,p)}};true}
            MotionEvent.ACTION_UP->{if(!moved)captureMode();true};else->true}}
        bubble=b
        return runCatching{wm.addView(b,p);true}.getOrElse{
            bubble=null
            Toast.makeText(this,"Floating tidak dapat ditampilkan: ${it.message}. Periksa izin Tampil di atas aplikasi.",Toast.LENGTH_LONG).show()
            false
        }
    }
    private fun captureMode(){if(busy||armed)return;if(mode==MODE_AREA){selectArea();return};area=null;capture()}
    private fun selectArea(){
        if(selection!=null)return
        bubble?.visibility=View.INVISIBLE;panel?.visibility=View.GONE
        lateinit var v:SelectionView
        v=SelectionView(this){r->runCatching{wm.removeView(v)};selection=null;area=r
            if(r.width()<dp(12)||r.height()<dp(12)){restoreUi();Toast.makeText(this,"Area terlalu kecil.",Toast.LENGTH_SHORT).show()}else capture()}
        selection=v
        val p=WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.START}
        runCatching{wm.addView(v,p)}.onFailure{selection=null;restoreUi()}
    }
    private inner class SelectionView(c:Context,val done:(Rect)->Unit):View(c){
        private val fill=Paint(3).apply{color=0x55358AC7;style=Paint.Style.FILL}
        private val edge=Paint(3).apply{color=0xFF358AC7.toInt();style=Paint.Style.STROKE;strokeWidth=dp(3).toFloat()}
        private val label=Paint(3).apply{color=Color.WHITE;textSize=dp(16).toFloat();typeface=Typeface.DEFAULT_BOLD}
        private var x1=0f;private var y1=0f;private var x2=0f;private var y2=0f
        init{setBackgroundColor(0x33000000);isClickable=true}
        override fun onDraw(c:Canvas){super.onDraw(c);c.drawText("Tarik untuk memilih area teks",dp(18).toFloat(),dp(42).toFloat(),label);if(x1!=x2||y1!=y2){val r=RectF(x1,y1,x2,y2);c.drawRect(r,fill);c.drawRect(r,edge)}}
        override fun onTouchEvent(e:MotionEvent):Boolean{when(e.action){
            MotionEvent.ACTION_DOWN->{x1=e.x;y1=e.y;x2=x1;y2=y1;invalidate();return true}
            MotionEvent.ACTION_MOVE->{x2=e.x;y2=e.y;invalidate();return true}
            MotionEvent.ACTION_UP->{x2=e.x;y2=e.y;done(Rect(x1.toInt().coerceAtMost(x2.toInt()),y1.toInt().coerceAtMost(y2.toInt()),x1.toInt().coerceAtLeast(x2.toInt()),y1.toInt().coerceAtLeast(y2.toInt())));return true}
        };return true}
    }
    private fun capture(){
        if(armed||busy)return
        if(mode==MODE_AUTO){
            showAutoShield()
            if(mode!=MODE_AUTO)return
        }
        armed=true;captureRetryCount=0
        panel?.visibility=View.GONE;bubble?.visibility=View.INVISIBLE
        // Keep STOP visible throughout capture, OCR, and speech so Auto can always be cancelled.
        handler.removeCallbacks(timeout);handler.removeCallbacks(retryFrame)
        handler.postDelayed(timeout,10000)
        handler.postDelayed(retryFrame,1800)
        requestFreshFrame()
    }
    private fun requestFreshFrame(){
        val d=display?:return
        val surface=reader?.surface?:return
        runCatching{d.setSurface(null)}
        handler.postDelayed({if(armed)runCatching{d.setSurface(surface)}},120)
    }
    private fun showAutoShield(){
        if(autoShield==null){
            val root=FrameLayout(this).apply{
                isClickable=true
                setBackgroundColor(0x01000000)
                setOnTouchListener{_,_->true}
            }
            val stop=Button(this).apply{
                text="■  STOP";isAllCaps=false;textSize=13f
                setTextColor(Color.WHITE)
                background=GradientDrawable().apply{setColor(0xFFB3261E.toInt());cornerRadius=dp(24).toFloat()}
                setPadding(dp(18),0,dp(18),0)
                contentDescription="Hentikan pembacaan otomatis"
                setOnClickListener{stopSelf()}
            }
            val lp=FrameLayout.LayoutParams(-2,dp(48),Gravity.TOP or Gravity.END).apply{
                topMargin=dp(12);marginEnd=dp(12)
            }
            root.addView(stop,lp)
            autoStopButton=stop;autoShield=root
        }
        if(!autoShieldAdded){
            val lp=WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.START}
            runCatching{wm.addView(autoShield,lp);autoShieldAdded=true}
                .onFailure{autoShield=null;autoStopButton=null;autoError("Tidak dapat mengunci sentuhan layar.")}
        }
    }
    private fun removeAutoShield(){
        autoShield?.let{if(autoShieldAdded)runCatching{wm.removeView(it)}}
        autoShieldAdded=false
    }
    private fun recognize(original:Bitmap){
        busy=true
        val b=try{
            val r=area?.let{scale(it,original.width,original.height)}?:contentRect(original.width,original.height)
            if(r.width()>0&&r.height()>0&&(r.left!=0||r.top!=0||r.right!=original.width||r.bottom!=original.height))Bitmap.createBitmap(original,r.left,r.top,r.width(),r.height())else original
        }catch(_:Exception){original}
        if(b!==original)original.recycle()
        try{
            recognizer.process(InputImage.fromBitmap(b,0)).addOnSuccessListener{result->
                passage=result.textBlocks.sortedWith(compareBy({it.boundingBox?.top?:0},{it.boundingBox?.left?:0}))
                    .joinToString("\n\n"){it.text.trim()}.trim()
                if(passage.isBlank()){
                    if(mode==MODE_AUTO)autoError("Tidak ada teks yang terbaca. Otomatisasi dihentikan.")
                    else{passage="Tidak ada teks yang terbaca pada layar ini.";showText(passage)}
                }else if(mode==MODE_AUTO)speakAuto() else showText(passage)
            }.addOnFailureListener{
                if(mode==MODE_AUTO)autoError("OCR gagal: "+it.message+". Otomatisasi dihentikan.")
                else showText("OCR gagal: "+it.message)
            }.addOnCompleteListener{
                b.recycle();busy=false
                if(mode==MODE_AUTO)autoStopButton?.visibility=View.VISIBLE else restoreUi()
            }
        }catch(e:Exception){
            b.recycle();busy=false
            if(mode==MODE_AUTO)autoError("OCR tidak dapat dijalankan: "+e.message)
            else{showText("OCR tidak dapat dijalankan: "+e.message);restoreUi()}
        }
    }
    private fun scale(r:Rect,w:Int,h:Int):Rect{val sx=w.toFloat()/resources.displayMetrics.widthPixels;val sy=h.toFloat()/resources.displayMetrics.heightPixels
        return Rect((r.left*sx).toInt().coerceIn(0,w-1),(r.top*sy).toInt().coerceIn(0,h-1),(r.right*sx).toInt().coerceIn(1,w),(r.bottom*sy).toInt().coerceIn(1,h))}
    private fun dim(n:String):Int{val id=resources.getIdentifier(n,"dimen","android");return if(id>0)resources.getDimensionPixelSize(id)else 0}
    private fun contentRect(w:Int,h:Int):Rect{val top=dim("status_bar_height");val bottom=dim("navigation_bar_height");val side=dim("navigation_bar_width")
        val landscape=resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
        return if(landscape&&side>0)Rect(0,top,(w-side).coerceAtLeast(1),(h-bottom).coerceAtLeast(1))else Rect(0,top,w,(h-bottom).coerceAtLeast(1))}
    private fun showText(text:String){
        val p=panel?:createPanel().also{panel=it};textView?.text=text
        if(!panelAdded){val lp=WindowManager.LayoutParams(-1,(resources.displayMetrics.heightPixels*.48f).toInt(),WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT).apply{gravity=Gravity.BOTTOM}
            runCatching{wm.addView(p,lp);panelAdded=true}.onFailure{Toast.makeText(this,"Panel tidak dapat dibuka.",Toast.LENGTH_LONG).show()}
        }else p.visibility=View.VISIBLE
    }
    private fun createPanel():LinearLayout{
        val box=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(dp(14),dp(8),dp(14),dp(12))
            background=GradientDrawable().apply{
                setColor(0xFFF8F7F2.toInt())
                cornerRadii=floatArrayOf(dp(20).toFloat(),dp(20).toFloat(),dp(20).toFloat(),dp(20).toFloat(),0f,0f,0f,0f)
            }
        }
        val header=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;orientation=LinearLayout.HORIZONTAL}
        header.addView(TextView(this).apply{
            text="Screen Story";textSize=18f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(0xFF20242B.toInt())
        },LinearLayout.LayoutParams(0,dp(44),1f))
        header.addView(ImageButton(this).apply{
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            contentDescription="Tutup panel, kembali ke Aa"
            background=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(0xFFE8E9EC.toInt())}
            setOnClickListener{closePanel()}
        },LinearLayout.LayoutParams(dp(44),dp(44)))
        box.addView(header)
        sectionLabel(box,"MODE MEMBACA")
        val modes=LinearLayout(this).apply{gravity=Gravity.CENTER;orientation=LinearLayout.HORIZONTAL}
        tool(modes,"Area"){mode=MODE_AREA;prefs.edit().putInt(PREF_MODE,mode).apply();closePanel();Toast.makeText(this,"Select Area aktif. Tap Aa untuk memilih area.",Toast.LENGTH_SHORT).show()}
        tool(modes,"Layar"){mode=MODE_FULL;prefs.edit().putInt(PREF_MODE,mode).apply();closePanel();captureMode()}
        tool(modes,"Otomatis"){if(!ReaderGestureService.isEnabled(this))Toast.makeText(this,"Aktifkan Accessibility terlebih dahulu.",Toast.LENGTH_LONG).show()else{mode=MODE_AUTO;prefs.edit().putInt(PREF_MODE,mode).apply();closePanel();captureMode()}}
        box.addView(modes,LinearLayout.LayoutParams(-1,dp(48)))
        sectionLabel(box,"KONTROL TEKS")
        val actions=LinearLayout(this).apply{gravity=Gravity.CENTER;orientation=LinearLayout.HORIZONTAL}
        tool(actions,"A−"){fontSize=(fontSize-2).coerceAtLeast(12f);textView?.textSize=fontSize}
        tool(actions,"A+"){fontSize=(fontSize+2).coerceAtMost(38f);textView?.textSize=fontSize}
        tool(actions,"Salin"){(getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Screen Story",passage));Toast.makeText(this,"Teks disalin.",Toast.LENGTH_SHORT).show()}
        tool(actions,"Bacakan"){speakManual()}
        box.addView(actions,LinearLayout.LayoutParams(-1,dp(48)))
        box.addView(Button(this).apply{
            text="Hentikan sesi";isAllCaps=false
            setTextColor(0xFFB3261E.toInt())
            setOnClickListener{stopSelf()}
        },LinearLayout.LayoutParams(-1,dp(44)).apply{topMargin=dp(6)})
        val scroll=ScrollView(this)
        textView=TextView(this).apply{
            textSize=fontSize;setTextColor(0xFF25282D.toInt());setTextIsSelectable(true)
            setPadding(dp(4),dp(10),dp(4),dp(22));setLineSpacing(dp(5).toFloat(),1.05f)
        }
        scroll.addView(textView,ViewGroup.LayoutParams(-1,-2))
        box.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        return box
    }
    private fun sectionLabel(parent:LinearLayout,label:String){
        parent.addView(TextView(this).apply{
            text=label;textSize=10f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(0xFF667085.toInt());setPadding(dp(2),dp(10),0,dp(2))
        },LinearLayout.LayoutParams(-1,dp(24)))
    }
    private fun tool(row:LinearLayout,label:String,action:()->Unit){
        row.addView(Button(this).apply{
            text=label;isAllCaps=false;textSize=11f;minWidth=dp(44)
            setPadding(dp(3),0,dp(3),0);setOnClickListener{action()}
        },LinearLayout.LayoutParams(0,dp(44),1f).apply{marginEnd=dp(4)})
    }
    private fun speakManual(){if(!ttsReady||passage.isBlank()){Toast.makeText(this,"TTS atau teks belum siap.",Toast.LENGTH_SHORT).show();return};tts?.speak(passage,TextToSpeech.QUEUE_FLUSH,null,"manual")}
    private fun speakAuto(){if(!ttsReady){autoError("Mesin TTS belum siap.");return};if(tts?.speak(passage,TextToSpeech.QUEUE_FLUSH,null,AUTO_ID)==TextToSpeech.ERROR)autoError("TTS tidak dapat membaca halaman.")}
    private fun advancePage(){
        if(mode!=MODE_AUTO)return
        panel?.visibility=View.GONE;bubble?.visibility=View.INVISIBLE
        removeAutoShield()
        val accepted=ReaderGestureService.swipeLeft(
            onCompleted={
                handler.post{
                    if(mode==MODE_AUTO){
                        showAutoShield()
                        handler.postDelayed({if(mode==MODE_AUTO){area=null;capture()}},700)
                    }
                }
            },
            onCancelled={handler.post{if(mode==MODE_AUTO)autoError("Gesture geser dibatalkan. Otomatisasi dihentikan.")}}
        )
        if(!accepted)autoError("Gesture tidak tersedia. Periksa izin Accessibility.")
    }
    private fun autoError(msg:String){
        tts?.stop();removeAutoShield()
        mode=MODE_FULL;prefs.edit().putInt(PREF_MODE,MODE_FULL).apply()
        showText(msg);restoreUi()
    }
    private fun restoreUi(){
        bubble?.visibility=View.VISIBLE
        if(panelAdded)panel?.visibility=View.VISIBLE
        if(mode==MODE_AUTO)autoStopButton?.visibility=View.VISIBLE
    }
    private fun closePanel(){
        panel?.let{if(panelAdded)runCatching{wm.removeView(it)}}
        panel=null;textView=null;panelAdded=false;bubble?.visibility=View.VISIBLE
    }
    private fun notification():Notification{val stop=PendingIntent.getService(this,1,Intent(this,ReaderCaptureService::class.java).setAction(ACTION_STOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(this,2,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("Screen Story aktif").setContentText("Tap Aa untuk membaca layar.").setContentIntent(open).setOngoing(true).addAction(android.R.drawable.ic_media_pause,"Hentikan",stop).build()}
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    override fun onDestroy(){handler.removeCallbacksAndMessages(null);runCatching{bubble?.let{wm.removeView(it)}};runCatching{panel?.let{if(panelAdded)wm.removeView(it)}};runCatching{selection?.let{wm.removeView(it)}}
        removeAutoShield();autoShield=null;autoStopButton=null
        bubble=null;panel=null;selection=null;panelAdded=false
        runCatching{reader?.setOnImageAvailableListener(null,null);reader?.close()};reader=null;runCatching{display?.release()};display=null
        runCatching{projection?.stop()};projection=null;runCatching{recognizer.close()};runCatching{tts?.stop();tts?.shutdown()};tts=null;prefs.edit().putBoolean(PREF_ACTIVE,false).apply();super.onDestroy()}
    override fun onBind(intent:Intent?):IBinder?=null
    companion object{
        const val EXTRA_RESULT_CODE="screenstory.resultCode";const val EXTRA_RESULT_DATA="screenstory.resultData";const val ACTION_STOP="com.gameocr.app.STOP"
        const val PREFS_NAME="screen_story_settings";const val PREF_TTS_ENGINE="tts_engine";const val PREF_TTS_LANGUAGE="tts_language";const val PREF_FONT_SIZE="font_size";const val PREF_MODE="reader_mode";const val PREF_ACTIVE="reader_active"
        const val MODE_AREA=1;const val MODE_FULL=2;const val MODE_AUTO=3
        private const val CHANNEL="screen_story_channel";private const val NOTIFICATION_ID=7312;private const val AUTO_ID="screen-story-auto"
    }
}
