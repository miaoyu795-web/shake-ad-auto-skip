package com.example.shake_ad_auto_skip;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.*;
import android.view.accessibility.AccessibilityManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.*;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.textfield.TextInputLayout;
import org.json.*;
import java.io.IOException;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    private static final int INK=0xff231f39, MUTED=0xff626078, PURPLE=0xff5940c5, TEAL=0xff007368;
    private ExecutionLog executionLog;
    private DashboardData data;
    private LinearLayout cards;
    private ScrollView scroll;
    private TextInputLayout searchBox;
    private EditText search;
    private TabLayout tabs;
    private int tab, limit=20;
    private final String[] queries={"","",""};

    @Override protected void onCreate(Bundle state) {
        setTheme(R.style.DashboardTheme);
        super.onCreate(state);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_main);
        WindowCompat.getInsetsController(getWindow(),getWindow().getDecorView()).setAppearanceLightStatusBars(true);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main),(v,insets)->{
            Insets i=insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(i.left,i.top,i.right,i.bottom);
            return insets;
        });
        cards=findViewById(R.id.cards);
        scroll=findViewById(R.id.scroll);
        tabs=findViewById(R.id.tabs);
        searchBox=findViewById(R.id.searchBox);
        search=findViewById(R.id.search);
        executionLog=new ExecutionLog(this);
        try { data=new DashboardData(this); }
        catch(Exception e){ text(cards,"无法读取本地规则，原有数据已保留。",16,INK,false); return; }
        for(String label:new String[]{"首页","规则与学习","执行日志"}) tabs.addTab(tabs.newTab().setText(label));
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable e){
                queries[tab]=e.toString();
                limit=20;
                render();
                scroll.scrollTo(0,0);
            }
        });
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener(){
            public void onTabSelected(TabLayout.Tab t){ select(t.getPosition()); }
            public void onTabUnselected(TabLayout.Tab t){}
            public void onTabReselected(TabLayout.Tab t){ scroll.smoothScrollTo(0,0); }
        });
        if(state!=null){
            queries[1]=state.getString("rules","");
            queries[2]=state.getString("logs","");
            tabs.selectTab(tabs.getTabAt(state.getInt("tab")));
        }
    }

    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        state.putInt("tab",tab);
        state.putString("rules",queries[1]);
        state.putString("logs",queries[2]);
    }

    @Override protected void onResume(){
        super.onResume();
        if(data!=null) refresh();
    }

    private void refresh(){
        data.refresh(executionLog.latest());
        render();
    }

    private void select(int position){
        tab=position;
        search.clearFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(),0);
        searchBox.setVisibility(tab==0?View.GONE:View.VISIBLE);
        searchBox.setHint(tab==1?"搜索应用名称、包名或 Activity":"搜索应用、包名或状态");
        search.setText(queries[tab]);
    }

    private void render(){
        cards.removeAllViews();
        if(tab==0) home();
        else if(tab==1) rules();
        else logs();
    }

    private boolean enabled(){
        AccessibilityManager manager=getSystemService(AccessibilityManager.class);
        if(!manager.isEnabled()) return false;
        for(AccessibilityServiceInfo info:manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)){
            ServiceInfo service=info.getResolveInfo().serviceInfo;
            if(getPackageName().equals(service.packageName)&&SkipService.class.getName().equals(service.name))return true;
        }
        String list=Settings.Secure.getString(getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        ComponentName target=new ComponentName(this,SkipService.class);
        if(list!=null)for(String s:list.split(":"))if(target.equals(ComponentName.unflattenFromString(s)))return true;
        return false;
    }

    private void home(){
        boolean on=enabled();
        LinearLayout status=card(on?0xffddf5ef:0xffebe7ff);
        text(status,"无障碍服务",15,on?TEAL:PURPLE,true);
        text(status,on?"●  已开启":"○  未开启",26,INK,true);
        text(status,on?"服务已启用，扫描和点击记录可在执行日志查看。":"请在系统设置中找到本工具并开启服务。",14,MUTED,false);
        if(!on) button(status,"去开启无障碍",true,()->{
            try{startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}
            catch(ActivityNotFoundException e){startActivity(new Intent(Settings.ACTION_SETTINGS));}
        });
        LinearLayout stats=card(Color.WHITE);
        LinearLayout row=row(stats);
        metric(row,data.builtins.length(),"内置规则",1);
        metric(row,data.learned.length(),"已学习规则",1);
        metric(row,data.today,"今日跳过",2);
        text(stats,"今日次数按本机日志估算，点击数字查看详情。",12,MUTED,false);
        LinearLayout learn=card(Color.WHITE);
        MaterialSwitch sw=toggle(learn,"学习模式",data.learning());
        sw.setOnCheckedChangeListener((v,b)->{data.setLearning(b);render();});
        text(learn,"开启后冷启动白名单内的 App，在广告页停留 1~2 秒，再回本工具确认。",14,MUTED,false);
        text(learn,"仅从现有日志提取触点。学习模式不会扫描名单外的应用。",13,PURPLE,false);
        if(data.pending!=null){
            DashboardData.Entry e=data.pending;
            text(learn,"待确认 · "+data.name(e.pkg),16,TEAL,true);
            text(learn,e.pkg+"\n"+e.activity+"\n"+e.touch,13,MUTED,false);
            button(learn,"确认保存",true,()->{
                try{data.confirm();refresh();tabs.selectTab(tabs.getTabAt(1));}
                catch(JSONException | IOException ex){toast("保存失败，原记录已保留");}
            });
            button(learn,"放弃本次",false,()->{data.setLearning(false);render();});
        }
        LinearLayout trust=card(0xffe1f5f1);
        text(trust,"✓  纯离线运行",16,TEAL,true);
        text(trust,"不申请网络权限   /   规则明文可审",14,TEAL,false);
    }

    private boolean matches(String s){
        return s.toLowerCase(Locale.ROOT).contains(queries[tab].trim().toLowerCase(Locale.ROOT));
    }

    private void updateLearned(int index, Boolean enabled){
        try {
            JSONArray updated = index < 0 ? new JSONArray() : new JSONArray(data.learned.toString());
            if(index >= 0){
                if(enabled == null) updated.remove(index);
                else updated.getJSONObject(index).put("enabled", enabled);
            }
            data.save(updated);
        } catch(JSONException | IOException ex){
            toast("更新失败，原记录已保留");
        }
        refresh();
    }

    private void rules(){
        text(cards,"内置规则来自 assets/rules.json，学习记录仅存本机，可查看、删除。",13,MUTED,false);
        section("已学习规则",data.learned.length());
        text(cards,"启用后该包名加入扫描白名单。关闭或删除学习记录不影响内置规则。",12,MUTED,false);
        int count=0;
        for(int i=0;i<data.learned.length();i++){
            int index=i;
            JSONObject r=data.learned.optJSONObject(i);
            String pkg=r.optString("package");
            if(!matches(data.name(pkg)+" "+r))continue;
            count++;
            LinearLayout c=card(Color.WHITE);
            MaterialSwitch sw=toggle(c,data.name(pkg),Boolean.TRUE.equals(r.opt("enabled")));
            sw.setOnCheckedChangeListener((v,b)->updateLearned(index,b));
            text(c,pkg+"\n"+r.optString("activity"),13,MUTED,false);
            text(c,r.optString("touch"),14,INK,false);
            button(c,"删除记录",false,()->confirm("删除这条学习记录？",()->updateLearned(index,null)));
        }
        if(count==0)text(cards,data.learned.length()==0?"暂无学习记录，可在首页开启学习模式。":"未找到匹配的学习记录",14,MUTED,false);
        if(data.learned.length()>0)button(cards,"清空全部学习记录",false,
                ()->confirm("清空全部学习记录？",()->updateLearned(-1,null)));
        section("内置规则",data.builtins.length());
        count=0;
        for(int i=0;i<data.builtins.length();i++){
            JSONObject r=data.builtins.optJSONObject(i);
            String pkg=r.optString("package"),activity=r.optString("activity");
            if(!matches(data.name(pkg)+" "+pkg+" "+activity))continue;
            count++;
            LinearLayout c=card(Color.WHITE);
            text(c,String.format(Locale.ROOT,"%02d   %s",i+1,data.name(pkg)),17,INK,true);
            text(c,pkg,14,PURPLE,false);
            text(c,"Activity   "+activity,13,MUTED,false);
        }
        if(count==0)text(cards,"未找到匹配的内置规则",14,MUTED,false);
    }
    private void logs(){
        LinearLayout actions=row(cards);
        boolean any=!data.entries.isEmpty();
        button(actions,"复制全部日志",true,this::copyLogs).setEnabled(any);
        button(actions,"清空日志",false,()->confirm("清空全部执行日志？",()->{executionLog.clear();refresh();})).setEnabled(any);
        text(cards,"最近 100 条 · 点卡片查看原文，分享前请检查隐私。",12,MUTED,false);
        int count=0;
        for(DashboardData.Entry e:data.entries){
            if(!matches(e.pkg+" "+data.name(e.pkg)+" "+e.tag+" "+e.summary)) continue;
            if(++count>limit)continue;
            LinearLayout c=card(Color.WHITE);
            LinearLayout top=row(c);
            TextView time=text(top,e.time,12,MUTED,false);
            time.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
            TextView tag=text(top,e.tag,12,TEAL,true);
            tag.setPadding(dp(10),dp(5),dp(10),dp(5));
            GradientDrawable chip=new GradientDrawable();
            chip.setCornerRadius(dp(18));
            boolean good=e.tag.equals("已跳过")||e.tag.equals("已学习");
            chip.setColor(good?0xffd8f6ec:0xffedeafb);
            tag.setTextColor(good?TEAL:PURPLE);
            tag.setBackground(chip);
            text(c,e.pkg.isEmpty()?"服务记录":data.name(e.pkg),16,INK,true);
            if(!e.pkg.equals(data.name(e.pkg)))text(c,e.pkg,13,MUTED,false);
            text(c,e.summary,14,MUTED,false).setMaxLines(3);
            c.setOnClickListener(v->new MaterialAlertDialogBuilder(this).setTitle("日志详情")
                    .setMessage(e.raw).setPositiveButton("完成",null).show());
        }
        if(count==0)text(card(Color.WHITE),any?"没有匹配的日志":"打开带开屏广告的 App，命中规则或学习到触点后，记录会显示在这里。",15,MUTED,false);
        if(count>limit)button(cards,"加载更多",false,()->{limit+=20;render();});
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout card(int color){
        MaterialCardView c=new MaterialCardView(this);
        c.setRadius(dp(22));c.setCardElevation(0);c.setStrokeWidth(0);c.setCardBackgroundColor(color);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.topMargin=dp(12);
        cards.addView(c,params);
        LinearLayout body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18),dp(12),dp(18),dp(18));
        c.addView(body,new FrameLayout.LayoutParams(-1,-2));
        return body;
    }

    private LinearLayout row(LinearLayout parent){
        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row,new LinearLayout.LayoutParams(-1,-2));
        return row;
    }

    private TextView text(LinearLayout parent,String value,int size,int color,boolean bold){
        TextView t=new TextView(this);
        t.setText(value);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(0,dp(6),0,0);
        t.setLineSpacing(dp(2),1);
        parent.addView(t,new LinearLayout.LayoutParams(-2,-2));
        return t;
    }

    private void section(String label,int count){
        text(cards,label+"  ·  "+count,17,INK,true).setPadding(0,dp(20),0,0);
    }

    private void metric(LinearLayout row,int n,String label,int page){
        LinearLayout col=new LinearLayout(this);
        col.setGravity(Gravity.CENTER);col.setOrientation(LinearLayout.VERTICAL);
        row.addView(col,new LinearLayout.LayoutParams(0,-2,1));
        text(col,String.valueOf(n),25,page==1?PURPLE:TEAL,true);
        text(col,label,13,MUTED,false);
        col.setOnClickListener(v->tabs.selectTab(tabs.getTabAt(page)));
    }

    private MaterialSwitch toggle(LinearLayout parent,String name,boolean checked){
        MaterialSwitch sw=new MaterialSwitch(this);
        sw.setText(name);sw.setTextSize(17);sw.setTextColor(INK);sw.setChecked(checked);
        parent.addView(sw,new LinearLayout.LayoutParams(-1,-2));
        return sw;
    }

    private MaterialButton button(LinearLayout parent,String label,boolean filled,Runnable action){
        MaterialButton b=new MaterialButton(this,null,filled?com.google.android.material.R.attr.materialButtonStyle:
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setCornerRadius(dp(15));b.setText(label);b.setMinHeight(dp(52));
        b.setPadding(dp(8),dp(10),dp(8),dp(10));
        b.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams lp=parent.getOrientation()==LinearLayout.HORIZONTAL?
                new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(10);
        if(lp.weight>0&&parent.getChildCount()>0)lp.setMarginStart(dp(8));
        parent.addView(b,lp);
        return b;
    }

    private void confirm(String title,Runnable action){
        new MaterialAlertDialogBuilder(this).setTitle(title).setMessage("此操作无法撤销。")
                .setNegativeButton("取消",null).setPositiveButton("确认",(d,w)->action.run()).show();
    }

    private void toast(String msg){Toast.makeText(this,msg,Toast.LENGTH_SHORT).show();}

    private void copyLogs() {
        String text = TextUtils.join("\n\n", executionLog.latest());
        if (text.isEmpty()) {
            return;
        }
        ClipData clip = ClipData.newPlainText(getString(R.string.log_title), text);
        PersistableBundle extras = new PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(extras);
        getSystemService(ClipboardManager.class).setPrimaryClip(clip);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, R.string.logs_copied, Toast.LENGTH_SHORT).show();
        }
    }
}
