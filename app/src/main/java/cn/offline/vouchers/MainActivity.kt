package cn.offline.vouchers
import android.app.*
import android.content.*
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.text.InputType
import android.widget.*
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.UUID
import java.util.Locale
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

class MainActivity:Activity(){

 companion object {
  internal var sessionFactory: ((Context, Bundle?) -> VoucherSession)? = null
  internal var processSession: VoucherSession? = null
  private const val STATUS_ALL = "all"
 }
 internal lateinit var session: VoucherSession; private set
 private val rows get()=session.rows
 private val loadError get()=session.loadError
 private val loading get()=session.loading
 private val busy get()=session.busy
 private val undo get()=session.undo
 private var page="home";private var selected:String?=null;private var editing:Voucher?=null
 private var query="";private var catFilter:String?=null;private var statusFilter:String=VoucherStatus.UNUSED.key;private var due=DueFilter.ALL;private var sort=SortOrder.EXPIRY
 private lateinit var root:LinearLayout;private var inputs=mutableMapOf<String,EditText>();private var categorySpinner:Spinner?=null;private var statusSpinner:Spinner?=null
 private var statusButtons:MutableMap<String,Button> = mutableMapOf();private var statusHint:TextView?=null
 private var renderedVersion=-1;private var showingReadState=false;private var foreground=false
 private var notificationRecord:String?=null;private var navigationPromptShowing=false
 private val clock=Handler(Looper.getMainLooper());private var displayedDay=LocalDate.now()
 private val dayRefresh=object:Runnable{override fun run(){if(LocalDate.now()!=displayedDay){displayedDay=LocalDate.now();renderSession()};clock.postDelayed(this,60_000)}}
 override fun onCreate(state:Bundle?){
  super.onCreate(state)
  session=processSession?:((sessionFactory?.invoke(applicationContext,state?.getBundle("session")))?:run{val app=applicationContext;VoucherSession(LocalVoucherOperations(app),saved=state?.getBundle("session"),afterDataChanged={ReminderCoordinator.requestRefresh(app)})}).also{processSession=it}
  notificationRecord=state?.getString("notificationRecord")?:intent.getStringExtra(ReminderNavigation.EXTRA_VOUCHER_ID)
  intent.removeExtra(ReminderNavigation.EXTRA_VOUCHER_ID)
  root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(0xFFF5F7F5.toInt());setOnApplyWindowInsetsListener{v,i->v.setPadding(dp(16),i.systemWindowInsetTop+dp(6),dp(16),i.systemWindowInsetBottom+dp(6));i}}
  setContentView(root)
  if(!session.loaded&&!session.loading&&session.loadError==null)session.load()
 }
 override fun onResume(){super.onResume();foreground=true;session.observe(this){renderSession()};clock.postDelayed(dayRefresh,60_000);if(sessionFactory==null)ReminderCoordinator.requestRefresh(applicationContext)}
 override fun onNewIntent(next:Intent){super.onNewIntent(next);setIntent(next);notificationRecord=next.getStringExtra(ReminderNavigation.EXTRA_VOUCHER_ID);next.removeExtra(ReminderNavigation.EXTRA_VOUCHER_ID);renderSession()}
 override fun onPause(){captureUi();foreground=false;session.detach(this);clock.removeCallbacks(dayRefresh);super.onPause()}
 override fun onDestroy(){session.detach(this);super.onDestroy()}
 override fun onSaveInstanceState(out:Bundle){captureUi();out.putBundle("session",session.save());out.putString("notificationRecord",notificationRecord);super.onSaveInstanceState(out)}
 private fun captureUi(){
  if(showingReadState||renderedVersion!=session.routeVersion)return
  val state=Bundle();state.putString("page",page);state.putString("id",selected);state.putString("query",query);state.putString("categoryFilter",catFilter);state.putString("statusFilter",statusFilter);state.putInt("due",due.ordinal);state.putInt("sort",sort.ordinal)
  if(page=="form"){
   editing?.let{state.putString("original",BackupCodec.encode(listOf(it),0))}
   inputs.forEach{(k,v)->state.putString("f"+k,v.text.toString())}
   categorySpinner?.let{state.putInt("cat",it.selectedItemPosition)};statusSpinner?.let{state.putInt("st",it.selectedItemPosition)}
  }
  session.ui=state
 }
 private fun renderSession(){
  if(!foreground)return
  captureUi()
  val state=Bundle(session.ui)
  query=state.getString("query").orEmpty();catFilter=state.getString("categoryFilter");statusFilter=state.getString("statusFilter")?.takeIf{it==STATUS_ALL||VoucherStatus.from(it)!=null}?:VoucherStatus.UNUSED.key;due=DueFilter.values().getOrElse(state.getInt("due")){DueFilter.ALL};sort=SortOrder.values().getOrElse(state.getInt("sort")){SortOrder.EXPIRY}
  showingReadState=loadError!=null||loading
  if(showingReadState){showReadState()}else when(state.getString("page")){
   "form"->showForm(state.getString("original")?.let{BackupCodec.decode(it).single()},state)
   "detail"->rows.firstOrNull{it.id==state.getString("id")}?.let{showDetail(it)}?:showHome()
   else->showHome()
  }
  renderedVersion=session.routeVersion
  enableButtons(root,!busy&&!loading&&loadError==null)
  // Retry buttons remain usable in the read-failure state; no write control is displayed there.
  if(loadError!=null)enableButtons(root,!busy&&!loading)
  openNotificationWhenReady()
 }
 private fun openNotificationWhenReady(){
  val id=notificationRecord?:return
  if(!session.ready()||navigationPromptShowing)return
  if(page=="form"&&dirty()){
   navigationPromptShowing=true
   AlertDialog.Builder(this).setTitle("打开到期提醒？").setMessage("当前有未保存的输入。放弃后可查看提醒对应的优惠。")
    .setNegativeButton("继续编辑"){_,_->notificationRecord=null}
    .setPositiveButton("放弃并查看"){_,_->notificationRecord=null;session.openRecord(id);renderSession()}
    .setOnCancelListener{notificationRecord=null}
    .setOnDismissListener{navigationPromptShowing=false}.show()
  }else{notificationRecord=null;session.openRecord(id);renderSession()}
 }
 private fun showReadState(){
  header("优惠记录",extras=false)
  root.addView(text(loadError?:"正在读取本地记录…"))
  if(session.notice.isNotEmpty())root.addView(text(session.notice))
  session.pendingMessage()?.let{root.addView(text(it))}
  if(!loading)root.addView(button("重试读取（不重复提交）"){session.load()})
 }
 private fun enableButtons(view:View,enabled:Boolean){if(view is Button)view.isEnabled=enabled;if(view is ViewGroup)for(i in 0 until view.childCount)enableButtons(view.getChildAt(i),enabled)}
 private fun dataReady():Boolean{if(!session.ready()){toast("本地记录尚未成功读取或操作处理中，请先重试读取");return false};return true}
 override fun onBackPressed(){if(busy){toast("正在处理，请稍候");return};if(page=="form"){if(dirty())AlertDialog.Builder(this).setTitle("放弃未保存的改动？").setMessage("草稿不会作为正式记录，是否放弃输入？").setNegativeButton("继续编辑",null).setPositiveButton("放弃"){_,_->editing?.let{showDetail(it)}?:showHome()}.show()else editing?.let{showDetail(it)}?:showHome()}else if(page=="detail")showHome()else super.onBackPressed()}
 private fun header(title:String,back:Boolean=false,extras:Boolean=true){root.removeAllViews();val h=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL};if(back)h.addView(button("‹"){onBackPressed()},LinearLayout.LayoutParams(dp(48),dp(48)));h.addView(TextView(this).apply{text=title;textSize=23f},LinearLayout.LayoutParams(0,dp(54),1f));if(!back&&extras)h.addView(button("提醒设置"){captureUi();ReminderNavigation.openSettings(this)});root.addView(h);if(!extras)return;if(session.notice.isNotEmpty())root.addView(text(session.notice));session.pendingMessage()?.let{root.addView(text(it));root.addView(button("重试所选文件"){captureUi();session.retryDocument()});root.addView(button("取消待处理文件"){session.discardDocument()})};session.preview?.let{preview(it)}}
 private fun showHome(){
  page="home";editing=null;selected=null;inputs.clear();header("优惠记录")
  val top=LinearLayout(this);top.addView(button("＋新增"){if(dataReady())showForm(null,null)},LinearLayout.LayoutParams(0,dp(48),1f));top.addView(button("导出"){if(loadError==null)picker(true)else toast("读取失败，无法导出")},LinearLayout.LayoutParams(0,dp(48),1f));top.addView(button("恢复"){if(loadError==null)picker(false)else toast("读取失败，无法恢复")},LinearLayout.LayoutParams(0,dp(48),1f));root.addView(top)
  val q=EditText(this).apply{hint="搜索名称、范围或备注";setSingleLine();setText(query)};q.addTextChangedListener(object:android.text.TextWatcher{override fun beforeTextChanged(s:CharSequence?,a:Int,c:Int,d:Int){};override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){query=s.toString();renderList()};override fun afterTextChanged(e:android.text.Editable?){}});root.addView(q,LinearLayout.LayoutParams(-1,dp(50)))
  val statusRow=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL};statusButtons=linkedMapOf();statusOptions().forEach{option->val chip=Button(this).apply{text=option.second;isAllCaps=false;textSize=13f;gravity=Gravity.CENTER;maxLines=1;minHeight=dp(48);setPadding(dp(2),0,dp(2),0);contentDescription="按状态筛选："+option.second;setOnClickListener{statusFilter=option.first;updateStatusControls();renderList()}};statusButtons[option.first]=chip;statusRow.addView(chip,LinearLayout.LayoutParams(0,dp(48),1f))};root.addView(statusRow)
  statusHint=TextView(this).apply{textSize=14f;setTextColor(0xFF5C6F67.toInt());setPadding(dp(8),dp(4),dp(8),dp(4))};root.addView(statusHint)
  val r=LinearLayout(this);r.addView(spinner(listOf("全部分类")+Category.values().map{it.label},(Category.values().indexOfFirst{it.key==catFilter}+1).coerceAtLeast(0)){catFilter=if(it==0)null else Category.values()[it-1].key;renderList()},LinearLayout.LayoutParams(0,dp(48),1f));r.addView(spinner(listOf("全部到期","已过期日","今日到期","未来7天","未填写"),due.ordinal){due=DueFilter.values()[it];renderList()},LinearLayout.LayoutParams(0,dp(48),1f));root.addView(r)
  root.addView(spinner(listOf("到期日近→远（同日金额低→高）","最近更新","金额高→低"),sort.ordinal){sort=SortOrder.values()[it];renderList()},LinearLayout.LayoutParams(-1,dp(48)))
  root.addView(button("清空搜索与筛选"){query="";catFilter=null;statusFilter=STATUS_ALL;due=DueFilter.ALL;showHome()})
  val sc=ScrollView(this);sc.addView(LinearLayout(this).apply{orientation=LinearLayout.VERTICAL});root.addView(sc,LinearLayout.LayoutParams(-1,0,1f));updateStatusControls();renderList()
 }
 private fun statusOptions():List<Pair<String,String>>{val counts=rows.groupingBy{it.status}.eachCount();return listOf(STATUS_ALL to "全部 ${rows.size}",VoucherStatus.UNUSED.key to "未使用 ${counts[VoucherStatus.UNUSED.key]?:0}",VoucherStatus.USED.key to "已使用 ${counts[VoucherStatus.USED.key]?:0}",VoucherStatus.EXPIRED.key to "已过期 ${counts[VoucherStatus.EXPIRED.key]?:0}")}
 private fun updateStatusControls(){statusButtons.forEach{option->val selected=option.key==statusFilter;option.value.isSelected=selected;option.value.setTextColor(if(selected)0xFF1E6B4F.toInt() else 0xFF31443E.toInt());option.value.setBackgroundColor(if(selected)0xFFDCEFE6.toInt() else 0xFFFFFFFF.toInt())};statusHint?.text=when(statusFilter){STATUS_ALL->"当前显示全部优惠 · 状态筛选只影响当前页面";VoucherStatus.UNUSED.key->"当前只显示未使用优惠 · 状态筛选只影响当前页面";VoucherStatus.USED.key->"当前只显示已使用优惠 · 状态筛选只影响当前页面";else->"当前只显示已过期优惠 · 状态筛选只影响当前页面"}}
 private fun renderList(){if(page!="home"||root.childCount==0)return;val sc=root.getChildAt(root.childCount-1) as? ScrollView?:return;val box=sc.getChildAt(0) as LinearLayout;box.removeAllViews();if(loading){box.addView(text("正在读取本地记录…"));return};if(loadError!=null){box.addView(text(loadError!!));box.addView(button("重试"){session.load()});return};if(rows.isEmpty()){box.addView(text("还没有优惠记录，点击新增开始记录。"));return};val found=VoucherRules.filtered(rows,query,catFilter,statusFilter.takeUnless{it==STATUS_ALL},due,sort,LocalDate.now());if(found.isEmpty()){box.addView(text("当前筛选下没有记录。"));box.addView(button("清空筛选"){query="";catFilter=null;statusFilter=STATUS_ALL;due=DueFilter.ALL;showHome()});return};found.forEach{v->val card=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(10),dp(12),dp(10));setBackgroundColor(-1)};card.minimumHeight=dp(96);card.isFocusable=true;card.contentDescription="查看记录："+v.name;card.addView(text(v.name,19f));card.addView(text((Category.from(v.category)?.label?:v.category)+" · "+VoucherRules.amountText(v.amountCents)));card.addView(text((VoucherStatus.from(v.status)?.label?:v.status)+" · "+(v.expiryDate?:"未填写")+" · "+(VoucherRules.dueHint(v,LocalDate.now())?:"")));card.setOnClickListener{showDetail(v)};val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);box.addView(card,lp)}}
 private fun showDetail(v:Voucher){page="detail";selected=v.id;editing=null;header("记录详情",true);root.addView(text(v.name,22f));val sc=ScrollView(this);val b=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};listOf("分类："+(Category.from(v.category)?.label?:v.category),"金额："+VoucherRules.amountText(v.amountCents),"到期日："+(v.expiryDate?:"未填写"),"到期时间："+(v.expiryTime?:"未填写"),"状态："+(VoucherStatus.from(v.status)?.label?:v.status),"到期提示："+(VoucherRules.dueHint(v,LocalDate.now())?:"无"),"适用范围："+v.scope.ifBlank{"未填写"},"备注："+v.notes.ifBlank{"无"}).forEach{b.addView(text(it))};b.addView(button("此记录的提醒与日历"){captureUi();ReminderNavigation.openSettings(this,v.id)});sc.addView(b);root.addView(sc,LinearLayout.LayoutParams(-1,0,1f));val r=LinearLayout(this);VoucherStatus.values().forEach{s->r.addView(button(s.label){changeStatus(v,s.key)},LinearLayout.LayoutParams(0,dp(48),1f))};root.addView(r);root.addView(button("编辑记录"){showForm(v,null)});undo?.takeIf{it.first==v.id&&it.third==v.updatedAt}?.let{root.addView(button("撤销状态更改"){captureUi();session.undoStatus()})}}
 private fun changeStatus(v:Voucher,s:String){if(!dataReady())return;captureUi();session.changeStatus(v,s)}
 private fun showForm(v:Voucher?,state:Bundle?){page="form";selected=v?.id?:state?.getString("id")?:UUID.randomUUID().toString();editing=v;header(if(v==null)"新增记录" else "编辑记录",true);val sc=ScrollView(this);val b=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};inputs=mutableMapOf();fun field(k:String,h:String,value:String,lines:Int=1,type:Int=InputType.TYPE_CLASS_TEXT):EditText{val e=EditText(this).apply{hint=h;setText(state?.getString("f"+k)?:value);inputType=if(lines>1)type or InputType.TYPE_TEXT_FLAG_MULTI_LINE else type;isSingleLine=lines==1;if(lines>1)minLines=lines;contentDescription=h};inputs[k]=e;b.addView(e,LinearLayout.LayoutParams(-1,dp(if(lines>1)96 else 54)));return e}
 val name=field("name","名称（必填）",v?.name?:"");b.addView(text("分类"));categorySpinner=spinner(Category.values().map{it.label},(Category.values().indexOfFirst{it.key==v?.category}).let{if(it<0)Category.OTHER.ordinal else it}){};b.addView(categorySpinner,LinearLayout.LayoutParams(-1,dp(48)));field("amount","金额（元，可空）",v?.amountCents?.let{"%d.%02d".format(Locale.ROOT,it/100,it%100)}?:"",type=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL);val date=field("date","到期日 YYYY-MM-DD，可空",v?.expiryDate?:"");date.setOnClickListener{val d=runCatching{VoucherRules.parseDate(date.text.toString())}.getOrNull()?:LocalDate.now();DatePickerDialog(this,{_,y,m,x->date.setText("%04d-%02d-%02d".format(Locale.ROOT,y,m+1,x))},d.year,d.monthValue-1,d.dayOfMonth).show()};b.addView(button("选择到期日"){date.performClick()});b.addView(button("清除到期日"){date.setText("")});field("time","到期时间 HH:mm（默认 23:59）",state?.getString("ftime")?:v?.expiryTime?:VoucherRules.DEFAULT_EXPIRY_TIME);b.addView(text("到期日只到日期；到期时间默认当天 23:59，过了这个时间就算到期。"));field("scope","适用范围（最多500字）",v?.scope?:"",2);b.addView(text("状态"));statusSpinner=spinner(VoucherStatus.values().map{it.label},(VoucherStatus.values().indexOfFirst{it.key==v?.status}).coerceAtLeast(0)){};b.addView(statusSpinner,LinearLayout.LayoutParams(-1,dp(48)));field("notes","备注（最多2000字）",v?.notes?:"",4);sc.addView(b);root.addView(sc,LinearLayout.LayoutParams(-1,0,1f));val r=LinearLayout(this);r.addView(button("取消"){onBackPressed()},LinearLayout.LayoutParams(0,dp(50),1f));r.addView(button("保存"){saveForm()},LinearLayout.LayoutParams(0,dp(50),1f));root.addView(r);if(state!=null){categorySpinner?.setSelection(state.getInt("cat",0));statusSpinner?.setSelection(state.getInt("st",0))};name.requestFocus()}
 private fun dirty():Boolean{val v=editing?:return inputs.values.any{it.text.isNotBlank()}||categorySpinner?.selectedItemPosition!=Category.OTHER.ordinal||statusSpinner?.selectedItemPosition!=VoucherStatus.UNUSED.ordinal;val x=inputs.mapValues{it.value.text.toString()};return x["name"]?.trim()!=v.name||x["scope"]!=v.scope||x["notes"]!=v.notes||x["date"]?.trim().orEmpty().ifBlank{null}!=v.expiryDate||runCatching{VoucherRules.parseExpiryTime(x["time"],x["date"]?.trim().orEmpty().isNotEmpty())}.getOrNull()!=v.expiryTime||x["amount"].orEmpty()!=(v.amountCents?.let{"%d.%02d".format(Locale.ROOT,it/100,it%100)}?:"")||Category.values().getOrNull(categorySpinner?.selectedItemPosition?:-1)?.key!=v.category||VoucherStatus.values().getOrNull(statusSpinner?.selectedItemPosition?:-1)?.key!=v.status}
 private fun saveForm(){if(busy||!dataReady())return;val x=inputs.mapValues{it.value.text.toString()};val n=x["name"]?.trim().orEmpty();if(n.isEmpty()||n.length>100){inputs["name"]?.error="名称须为1–100字";return};val amount=try{VoucherRules.parseAmount(x["amount"].orEmpty())}catch(e:Exception){inputs["amount"]?.error=e.message;return};val date=x["date"].orEmpty().trim().ifBlank{null};try{VoucherRules.parseDate(date)}catch(e:Exception){inputs["date"]?.error=e.message;return};val expiryTime=try{VoucherRules.parseExpiryTime(x["time"],date!=null)}catch(e:Exception){inputs["time"]?.error=e.message;return};if(x["scope"].orEmpty().length>500||x["notes"].orEmpty().length>2000){if(x["scope"].orEmpty().length>500)inputs["scope"]?.error="适用范围不能超过500字";if(x["notes"].orEmpty().length>2000)inputs["notes"]?.error="备注不能超过2000字";return};val old=editing;val now=System.currentTimeMillis();val v=Voucher(old?.id?:selected?:UUID.randomUUID().toString(),n,Category.values()[categorySpinner?.selectedItemPosition?:0].key,amount,date,expiryTime,x["scope"].orEmpty(),VoucherStatus.values()[statusSpinner?.selectedItemPosition?:0].key,x["notes"].orEmpty(),old?.createdAt?:now,maxOf(now,(old?.updatedAt?:now)+1));captureUi();session.saveRecord(v,old)}
 private fun picker(export:Boolean){
  if(!dataReady())return
  captureUi()
  val code=try{session.beginDocument(export)}catch(e:IllegalStateException){toast(e.message.orEmpty());return}
  val intent=Intent(if(export)Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE)
  intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
  if(export)intent.putExtra(Intent.EXTRA_TITLE,"优惠记录备份.json")
  try{startActivityForResult(intent,code)}catch(_:ActivityNotFoundException){session.cancelDocumentRequest(code);toast("系统文件选择器不可用，请检查系统文件应用")}
 }
 @Deprecated("System document picker") override fun onActivityResult(code:Int,result:Int,data:Intent?){
  super.onActivityResult(code,result,data)
  val uri=data?.data
  if(result==RESULT_OK&&uri!=null&&(data.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)!=0){
   try{val read=(data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)!=0;val write=(data.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=0;when{read&&write->contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION);read->contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);write->contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_WRITE_URI_PERMISSION)}}catch(_:SecurityException){/* Transient grants survive Activity recreation; expiry has a visible reselect path. */}
  }
  captureUi();session.documentResult(code,result,uri,data?.flags?:0)
 }
 private fun preview(p:ImportPreview){
  // Preview stays in process-owned state; rebuilding the view never consumes it.
  root.addView(text("恢复预览：共"+p.records.size+"条，新增"+p.newCount+"，相同重复"+p.sameCount+"，冲突"+p.conflictCount+"。本地记录不会被覆盖，冲突跳过；不同标识视为不同记录。"))
  root.addView(button(if(p.records.isEmpty())"完成预览" else "确认合并"){captureUi();session.commitPreview()})
  root.addView(button("取消恢复预览"){session.cancelPreview()})
 }
 private fun spinner(items:List<String>,selected:Int,params:LinearLayout.LayoutParams?=null,change:(Int)->Unit):Spinner{val s=Spinner(this);s.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,items);s.setSelection(selected.coerceIn(items.indices));s.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{override fun onNothingSelected(p:AdapterView<*>?){};override fun onItemSelected(p:AdapterView<*>?,v:View?,pos:Int,id:Long){change(pos)}};if(params!=null)s.layoutParams=params;return s}
 private fun button(t:String,f:()->Unit)=Button(this).apply{text=t;minHeight=dp(48);setOnClickListener{f()}};private fun text(t:String,size:Float=16f)=TextView(this).apply{text=t;textSize=size;setTextColor(0xFF31443E.toInt());setPadding(dp(8),dp(8),dp(8),dp(8))};private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt();private fun toast(s:String){Toast.makeText(this,s,Toast.LENGTH_LONG).show()}
}

/** Process-owned work: only application Context, immutable requests and a detachable foreground observer. */
internal interface VoucherOperations {
    fun all(): List<Voucher>
    fun insert(v: Voucher)
    fun update(v: Voucher, expected: Long)
    fun status(v: Voucher, status: String): Voucher
    fun undo(id: String, status: String, expected: Long): Voucher
    fun preview(records: List<Voucher>): ImportPreview
    fun commit(preview: ImportPreview): ImportResult
    fun export(uri: Uri): Int
    fun read(uri: Uri): ImportPreview
}

internal class LocalVoucherOperations(context: Context) : VoucherOperations {
    private val app = context.applicationContext
    private val store = VoucherStore(app)
    override fun all() = store.all()
    override fun insert(v: Voucher) { store.insert(v) }
    override fun update(v: Voucher, expected: Long) { store.update(v, expected) }
    override fun status(v: Voucher, status: String) = store.setStatus(v.id, status, v.updatedAt, System.currentTimeMillis())
    override fun undo(id: String, status: String, expected: Long) = store.undoStatus(id, status, expected, System.currentTimeMillis())
    override fun preview(records: List<Voucher>) = store.makePreview(records)
    override fun commit(preview: ImportPreview) = store.commitImport(preview)
    override fun export(uri: Uri): Int {
        val records = store.all()
        val json = BackupCodec.encode(records, System.currentTimeMillis())
        app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)); it.flush() }
            ?: error("无法打开目标文件，请重新选择位置")
        return records.size
    }
    override fun read(uri: Uri): ImportPreview {
        val out = ByteArrayOutputStream()
        app.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(out.size() + n <= BackupCodec.MAX_BYTES) { "文件超过20MiB限制" }
                out.write(buffer, 0, n)
            }
        } ?: error("无法读取文件，请重新选择文件")
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString()
        return store.makePreview(BackupCodec.decode(text))
    }
}

internal data class PendingDocument(val code: Int, val export: Boolean, val uri: String, val flags: Int, var failed: Boolean = false)
internal class VoucherSession(
    private val operations: VoucherOperations,
    private val executor: java.util.concurrent.Executor = Executors.newSingleThreadExecutor(),
    private val post: ((() -> Unit) -> Unit) = { Handler(Looper.getMainLooper()).post(it) },
    saved: Bundle? = null,
    private val afterDataChanged: () -> Unit = {}
) {
    var ui = saved?.getBundle("ui") ?: Bundle().apply { putString("page", "home") }
    var rows = emptyList<Voucher>(); private set
    var loading = false; private set
    var loaded = false; private set
    var busy = false; private set
    var loadError: String? = null; private set
    var notice = saved?.getString("notice").orEmpty(); private set
    var preview: ImportPreview? = null; private set
    var undo: Triple<String, String, Long>? = null; private set
    var routeVersion = 0; private set
    private var listener: (() -> Unit)? = null
    private var observer: Any? = null
    private var nextCode = saved?.getInt("nextCode", 1000) ?: 1000
    private var activeCode = saved?.getInt("activeCode", -1) ?: -1
    private var activeExport = saved?.getBoolean("activeExport") ?: false
    private var pending = saved?.getBundle("document")?.let {
        // Across process death a previously running stream must be explicitly retried, never silently replayed.
        PendingDocument(it.getInt("code"), it.getBoolean("export"), it.getString("uri")!!, it.getInt("flags"), it.getBoolean("failed"))
    }
    private var documentRunning = false
    private fun changed() { listener?.invoke() }
    fun observe(owner: Any, render: () -> Unit) { observer = owner; listener = render; render() }
    fun detach(owner: Any) { if (observer === owner) { observer = null; listener = null } }
    fun save(): Bundle = Bundle().apply {
        putBundle("ui", Bundle(ui)); putString("notice", notice)
        putInt("nextCode", nextCode); putInt("activeCode", activeCode); putBoolean("activeExport", activeExport)
        pending?.let { p -> putBundle("document", Bundle().apply {
            putInt("code", p.code); putBoolean("export", p.export); putString("uri", p.uri); putInt("flags", p.flags)
            putBoolean("failed", p.failed || documentRunning)
        }) }
    }
    fun ready() = loaded && !loading && loadError == null && !busy
    fun load() {
        if (loading || busy) return
        loading = true; changed()
        executor.execute {
            val result = runCatching { operations.all() }
            if (result.isSuccess) refreshReminders()
            post {
                loading = false
                result.fold({ rows = it; loaded = true; loadError = null }, {
                    loadError = "读取本地记录失败，原数据未被清空：" + it.message
                })
                changed(); drainDocument()
            }
        }
    }
    private fun route(page: String, record: Voucher? = null) {
        ui.putString("page", page); ui.putString("id", record?.id)
        ui.remove("original")
        routeVersion++
    }
    private fun refreshReminders() { runCatching(afterDataChanged) }
    fun openRecord(id: String) {
        if (!ready()) return
        val record = rows.firstOrNull { it.id == id }
        route(if (record == null) "home" else "detail", record)
        if (record == null) notice = "该提醒对应的记录已不存在。"
    }
    /** Transaction return is the commit boundary. A subsequent read can never turn it into a write failure. */
    private fun <T> write(success: (T) -> String, committed: (T) -> Unit, transaction: () -> T) {
        if (!ready()) return
        busy = true; changed()
        executor.execute {
            val result = runCatching(transaction)
            if (result.isFailure) {
                post { busy = false; notice = "操作未提交，输入和原记录已保留：" + result.exceptionOrNull()?.message; changed() }
            } else {
                val value = result.getOrThrow()
                refreshReminders()
                val refreshed = runCatching { operations.all() }
                post {
                    busy = false
                    committed(value)
                    notice = success(value)
                    refreshed.fold({ rows = it; loaded = true; loadError = null }, {
                        loadError = notice + "，但重新读取失败：" + it.message + "。请仅重试读取，勿重复提交。"
                    })
                    changed()
                }
            }
        }
    }
    fun saveRecord(record: Voucher, old: Voucher?) = write(
        success = { _: Unit -> "记录已保存。当前搜索和筛选可能隐藏此记录，可清空查看。" },
        committed = { route("detail", record) },
        transaction = { if (old == null) operations.insert(record) else operations.update(record, old.updatedAt) }
    )
    fun changeStatus(record: Voucher, status: String) = write(
        success = { _: Voucher -> "状态已更新。当前筛选可能隐藏此记录。" },
        committed = { undo = Triple(record.id, record.status, it.updatedAt); route("detail", it) },
        transaction = { operations.status(record, status) }
    )
    fun undoStatus() {
        val previous = undo ?: return
        write(success = { _: Voucher -> "状态已撤销" }, committed = { undo = null; route("detail", it) },
            transaction = { operations.undo(previous.first, previous.second, previous.third) })
    }
    fun cancelPreview() { preview = null; changed() }
    fun commitPreview() {
        val current = preview ?: return
        if (current.records.isEmpty()) { cancelPreview(); return }
        write(success = { r: ImportResult -> "已恢复：新增" + r.added + "、重复" + r.identical + "、冲突跳过" + r.conflicts + "。当前筛选可能隐藏新增项。" },
            committed = { preview = null; route("home") }, transaction = { operations.commit(current) })
    }
    fun beginDocument(export: Boolean): Int {
        check(ready() && pending == null && activeCode == -1) { "已有待处理文件操作" }
        activeCode = ++nextCode; activeExport = export
        return activeCode
    }
    fun cancelDocumentRequest(code: Int) { if (activeCode == code) { activeCode = -1; notice = "已取消文件选择"; changed() } }
    fun documentResult(code: Int, result: Int, uri: Uri?, flags: Int) {
        if (code != activeCode || pending != null) return // A delivered request has one result, including cancel.
        if (result != Activity.RESULT_OK) { cancelDocumentRequest(code); return }
        if (uri == null) { activeCode = -1; notice = "文件选择未返回位置，请重新选择"; changed(); return }
        pending = PendingDocument(code, activeExport, uri.toString(), flags)
        activeCode = -1
        notice = "文件已选择，等待本地记录成功读取后处理。"
        changed(); drainDocument()
    }
    fun pendingMessage(): String? = pending?.let {
        when { documentRunning -> "正在处理已选择文件…"
            it.failed -> "文件操作尚未完成，可重试该文件；授权失效时请取消并重新选择。"
            loadError != null -> "已保留所选文件，请先重试读取本地记录。"
            else -> "已保留所选文件，等待数据就绪。" }
    }
    fun retryDocument() { pending?.failed = false; drainDocument() }
    fun discardDocument() { if (!documentRunning) { pending = null; notice = "已取消待处理文件操作"; changed() } }
    private fun drainDocument() {
        val request = pending ?: return
        if (!ready() || request.failed || documentRunning) return
        documentRunning = true; busy = true; changed()
        executor.execute {
            val result = runCatching {
                if (request.export) operations.export(Uri.parse(request.uri)) else operations.read(Uri.parse(request.uri))
            }
            post {
                busy = false; documentRunning = false
                result.fold({ value ->
                    pending = null
                    if (request.export) notice = "已导出" + value + "条记录"
                    else { preview = value as ImportPreview; notice = "恢复文件已读取，请确认预览；尚未写入数据库。" }
                }, { failure ->
                    request.failed = true
                    notice = if (request.export) "导出未完成，目标文件可能不完整：" + failure.message
                        else "恢复文件未导入：" + failure.message
                })
                changed()
            }
        }
    }
}
