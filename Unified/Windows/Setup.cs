using System;
using System.IO;
using System.Diagnostics;
using System.IO.Compression;
using System.Reflection;
using System.Drawing;
using System.Windows.Forms;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using Microsoft.Win32;
using System.Collections.Generic;
[assembly:AssemblyTitle("番映互联")]
[assembly:AssemblyVersion("3.8.27.0")]
class Wizard:Form {
 static string root=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"BanYingConnect");
 static string work=Path.Combine(root,"work"), installed=Path.Combine(root,"BanYing.exe"), exe=Application.ExecutablePath;
 static string runKey=@"Software\Microsoft\Windows\CurrentVersion\Run",appKey=@"Software\Microsoft\Windows\CurrentVersion\Uninstall\BanYingConnect";
 static string system=Environment.GetFolderPath(Environment.SpecialFolder.System);
 static JavaScriptSerializer json=new JavaScriptSerializer();
 static string Quote(string x){return "\""+x+"\"";}
 static Process Node(string args,bool pair){
  var si=new ProcessStartInfo(Path.Combine(root,"node.exe"),args){WorkingDirectory=root,CreateNoWindow=true,UseShellExecute=false,RedirectStandardInput=pair,RedirectStandardOutput=pair};
  si.EnvironmentVariables.Remove("NODE_OPTIONS");si.EnvironmentVariables.Remove("NODE_PATH");
  return Process.Start(si);
 }
 static Process Worker(){
  try{
   var p=Process.GetProcessById(int.Parse(File.ReadAllText(Path.Combine(work,"pid"))));
   if(String.Equals(p.MainModule.FileName,Path.Combine(root,"node.exe"),StringComparison.OrdinalIgnoreCase))return p;
  }catch{}return null;
 }
 static void Stop(){var p=Worker();if(p!=null){p.Kill();p.WaitForExit(5000);}}
 static void Start(){
  if(Worker()!=null)return;
  var p=Node("bridge.cjs "+Quote(Path.Combine(system,@"WindowsPowerShell\v1.0\powershell.exe")),false);
  File.WriteAllText(Path.Combine(work,"pid"),p.Id.ToString());
  if(p.WaitForExit(1200))throw new Exception("服务启动失败，请检查端口 38761 是否已占用。");
 }
 static bool ValidPlayer(string path){
  return !String.IsNullOrWhiteSpace(path)&&File.Exists(Path.Combine(path,"Cache","dandanplay.litedb"))&&File.Exists(Path.Combine(path,"LiteDB.dll"));
 }
 static bool Launchable(string dir){
  return !String.IsNullOrWhiteSpace(dir)&&Path.IsPathRooted(dir)&&!dir.StartsWith(@"\\")&&
   File.Exists(Path.Combine(dir,"dandanplay.exe"))&&File.Exists(Path.Combine(dir,"LiteDB.dll"));
 }
 static string RunningPlayer(){
  foreach(var proc in Process.GetProcessesByName("dandanplay"))using(proc)try{
   if(proc.SessionId!=Process.GetCurrentProcess().SessionId)continue;
   var path=Path.GetDirectoryName(proc.MainModule.FileName);
   if(Launchable(path))return path;
  }catch{}
  return "";
 }
 static string DetectPlayer(){
  var running=RunningPlayer();
  if(running!="")return running;
  foreach(string hive in new[]{"HKEY_CURRENT_USER","HKEY_LOCAL_MACHINE"})try{
   var file=Registry.GetValue(hive+@"\Software\Microsoft\Windows\CurrentVersion\App Paths\dandanplay.exe","",null) as string;
   if(!String.IsNullOrEmpty(file)){
    var dir=Path.GetDirectoryName(file.Trim('"'));
    if(Launchable(dir))return dir;
   }
  }catch{}
  foreach(var folder in new[]{Environment.SpecialFolder.DesktopDirectory,Environment.SpecialFolder.CommonDesktopDirectory,Environment.SpecialFolder.Programs,Environment.SpecialFolder.CommonPrograms})try{
   string rootDir=Environment.GetFolderPath(folder);
   if(rootDir=="")continue;
   var dirs=new List<string>{rootDir};
   foreach(var child in Directory.GetDirectories(rootDir))
    if(IsPlayerName(Path.GetFileName(child)))dirs.Add(child);
   foreach(var dir in dirs)foreach(var link in Directory.GetFiles(dir,"*.lnk")){
    if(!IsPlayerName(Path.GetFileName(link)))continue;
    // Read only the target, never run a shortcut or pass its arguments.
    var type=Type.GetTypeFromProgID("WScript.Shell");
    var obj=type.InvokeMember("CreateShortcut",BindingFlags.InvokeMethod,null,Activator.CreateInstance(type),new object[]{link});
    var file=(string)obj.GetType().InvokeMember("TargetPath",BindingFlags.GetProperty,null,obj,null);
    if(String.Equals(Path.GetFileName(file),"dandanplay.exe",StringComparison.OrdinalIgnoreCase)&&Launchable(Path.GetDirectoryName(file)))return Path.GetDirectoryName(file);
   }
  }catch{}
  foreach(string parent in new[]{Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86),Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),@"D:\apps",@"C:\apps"}){
   if(parent=="")continue;
   var dir=Path.Combine(parent,"dandanplay");
   if(Launchable(dir))return dir;
  }
  return "";
 }
 static bool IsPlayerName(string name){
  return name.Contains("弹弹")||name.IndexOf("dandanplay",StringComparison.OrdinalIgnoreCase)>=0;
 }
 static void EnsurePlayer(string dir){
  if(!Launchable(dir))return;
  var running=RunningPlayer();
  if(running==""){
   using(var proc=Process.Start(new ProcessStartInfo(Path.Combine(dir,"dandanplay.exe")){
    WorkingDirectory=dir,UseShellExecute=false})){
    try{proc.WaitForInputIdle(8000);}catch(InvalidOperationException){}
   }
  }else if(!String.Equals(running,dir,StringComparison.OrdinalIgnoreCase)){
   if(ValidPlayer(dir))return; // A different portable library was explicitly selected.
   throw new Exception("正在运行的弹弹play 与所选目录不同。请核对播放器目录。");
  }
  for(int n=0;n<80;n++){
   var db=new FileInfo(Path.Combine(dir,"Cache","dandanplay.litedb"));
   if(db.Exists&&db.Length>0)return;
   System.Threading.Thread.Sleep(250);
  }
  throw new Exception("弹弹play 尚未生成片库。请完成首次启动，确认播放器目录后再点「检查片库」。");
 }
 // Run the same reader as the installed service, without changing the live configuration or pairing.
 static string CheckIndex(string cfg,bool standalone=false){
  var temp=Path.Combine(Path.GetTempPath(),"BanYing-"+Guid.NewGuid().ToString("N"));
  Directory.CreateDirectory(Path.Combine(temp,"work"));
  try{
   using(var z=new ZipArchive(Assembly.GetExecutingAssembly().GetManifestResourceStream("payload")))
    foreach(var name in standalone?new[]{"node.exe","catalog.cjs","series.cjs","folders.cjs","mapping.cjs","calendar.gz","aliases.gz"}:new[]{"index.ps1"})z.GetEntry(name).ExtractToFile(Path.Combine(temp,name));
   File.WriteAllText(Path.Combine(temp,"work","config.json"),cfg);
   var si=new ProcessStartInfo(Path.Combine(system,@"WindowsPowerShell\v1.0\powershell.exe"),
    "-NoProfile -NonInteractive -ExecutionPolicy RemoteSigned -File index.ps1 -CheckLibrary"){
    WorkingDirectory=temp,CreateNoWindow=true,UseShellExecute=false,RedirectStandardOutput=true,RedirectStandardError=true};
   if(standalone){si.FileName=Path.Combine(temp,"node.exe");si.Arguments="catalog.cjs";}
   using(var proc=Process.Start(si)){
    var output=proc.StandardOutput.ReadToEndAsync();
    var errors=proc.StandardError.ReadToEndAsync();
    if(!proc.WaitForExit(90000)){proc.Kill();proc.WaitForExit();throw new Exception("片库检查超时，请确认电脑磁盘可用后重试。");}
    if(proc.ExitCode!=0){
     if(standalone)throw new Exception("独立片库检查失败，请确认视频目录可以读取。");
     var err=errors.Result;
     if(err.Contains("PSSecurityException"))throw new Exception("Windows 阻止运行片库脚本。请检查脚本策略及弹弹play 文件来源。");
     throw new Exception("弹弹play 片库读取失败。请检查 Cache 权限、LiteDB.dll 和数据库版本。\n"+err.Substring(0,Math.Min(350,err.Length)));
    }
    var counts=output.Result.Trim().Split(',');
    int total,shared,matched;
    if(counts.Length!=3||!int.TryParse(counts[0],out total)||!int.TryParse(counts[1],out shared)||!int.TryParse(counts[2],out matched))
     throw new Exception("未收到片库检查结果，请检查 Windows PowerShell。");
    if(standalone)return "番映独立片库 · "+total+" 个视频，自动分组 "+shared+" 部，共 "+matched+" 个文件。其余视频可从电脑文件打开。";
    if(total==0)return "这个弹弹play 数据库没有视频，请确认播放器目录，或先在弹弹play 中添加视频。";
    if(shared==0)return "弹弹play 有 "+total+" 条记录，共享目录中可访问的片库视频为 0。请添加实际存放视频的文件夹。";
    if(matched==0)return "共享目录中有 "+shared+" 个片库视频，但尚无番剧匹配。请在弹弹play 中识别番剧。";
    return "已匹配 "+matched+" 个番剧文件。弹弹play 共 "+total+" 条记录，所选目录内可读取 "+shared+" 个片库视频。";
   }
  }finally{try{Directory.Delete(temp,true);}catch{}}
 }
 static string ProbeLibrary(){
  try{
   var pair=json.Deserialize<Dictionary<string,object>>(File.ReadAllText(Path.Combine(work,"peer.json")));
   using(var client=new System.Net.WebClient()){
    client.Proxy=null;client.Encoding=System.Text.Encoding.UTF8;

    for(int i=0;i<30;i++){
     System.Threading.Thread.Sleep(500);
     client.Headers["x-shelf"]=(string)pair["key"];
     var state=json.Deserialize<Dictionary<string,object>>(client.DownloadString("http://127.0.0.1:38761/state"));
     if(!(bool)state["initializing"]&&(bool)state["online"])return "头显已连接。"+(string)state["libraryStatus"];
     if(i==29)return (bool)state["online"]?"头显已连接，片库仍在扫描。":"设置已保存，头显当前离线。请打开番映，检查地址和网络隔离。若头显重装过，请重新配对。\n"+(string)state["libraryStatus"];
    }
   }
  }catch{}
  return "配对已保存，但未能读取互联状态。请检查本机 38761 端口是否被占用。";
 }
 static void Extract(string dir){
  Directory.CreateDirectory(dir);
  using(var z=new ZipArchive(Assembly.GetExecutingAssembly().GetManifestResourceStream("payload"))){
   foreach(var e in z.Entries){
    if(e.Name!=e.FullName||e.Name.Contains(":"))throw new InvalidDataException();
    e.ExtractToFile(Path.Combine(dir,e.Name),true);
   }
  }
 }
 static void Remove(){
  if(MessageBox.Show("停止后台互联并移除自动启动和配对？不会改动弹弹play和视频文件。","卸载番映互联",MessageBoxButtons.YesNo)!=DialogResult.Yes)return;
  Stop();using(var k=Registry.CurrentUser.CreateSubKey(runKey)){k.DeleteValue("BanYingConnect",false);}
  Registry.CurrentUser.DeleteSubKeyTree(appKey,false);
  foreach(var name in new[]{"peer.json","peer.tmp","config.json","pid","history.json","written.json","write-queue.json","library.json","snapshot.litedb","snapshot-log.litedb","library.tmp"})File.Delete(Path.Combine(work,name));
  foreach(var f in Directory.GetFiles(work,"dm-*"))if(System.Text.RegularExpressions.Regex.IsMatch(Path.GetFileName(f),@"^dm-[0-9a-f-]{36}\.(json|stamp|tmp|in)$"))File.Delete(f);
  using(var z=new ZipArchive(Assembly.GetExecutingAssembly().GetManifestResourceStream("payload")))foreach(var e in z.Entries)File.Delete(Path.Combine(root,e.Name));
  MessageBox.Show("已移除服务。关闭后可删除 %LOCALAPPDATA%\\BanYingConnect 中剩余的安装程序。");
 }
 [STAThread]static void Main(string[] args){
  Application.EnableVisualStyles();
  try{
   if(args.Length==1&&args[0]=="/run"){Start();return;}
   if(args.Length==1&&args[0]=="/remove"){Remove();return;}
   Application.Run(new Wizard());
  }catch(Exception e){if(args.Length==0)MessageBox.Show(e.Message,"番映互联");}
 }
 CheckBox metadata=new CheckBox();
 TextBox player=new TextBox(),ip=new TextBox();
 ListBox roots=new ListBox();
 Label status=new Label();Button apply=new Button(),check=new Button();CheckBox auto=new CheckBox(),sync=new CheckBox();
 bool busy,paired;
 CheckBox replace=new CheckBox();
 Label prompt=new Label();
 void Mode(){
  bool reuse=paired&&!replace.Checked;
  apply.Text=reuse?"保存并重连":"安装并连接";
  prompt.Text=reuse?"已保存头显配对。可直接更新片库，无需再次配对。":"先连接 PICO 互联，再到头显「连接电脑」中点「开始配对」。";
  status.Text=reuse?"共享范围将应用到上次配对的头显。更换头显请勾选「重新配对」。":"请在两端核对配对码。未勾选同步时只读访问弹弹play。";
 }
 T Add<T>(T c,string text,int x,int y,int w,int h) where T:Control{
  c.Text=text;c.SetBounds(x,y,w,h);Controls.Add(c);return c;
 }
 void Folder(string title,TextBox box,int y){
  Add(new Label(),title,26,y,535,24);Add(box,"",26,y+27,436,30);
  Add(new Button(),"选择…",472,y+25,84,32).Click+=(s,e)=>{using(var d=new FolderBrowserDialog()){d.Description=title;if(d.ShowDialog()==DialogResult.OK)box.Text=d.SelectedPath;}};
 }
 Wizard(){
  Text="番映互联   ·   Windows x64";Font=new Font("Microsoft YaHei UI",10);BackColor=Color.White;
  StartPosition=FormStartPosition.CenterScreen;FormBorderStyle=FormBorderStyle.FixedDialog;MaximizeBox=false;
  ClientSize=new Size(584,600);
  Add(new Label(),"把电脑片库带进番映",24,21,535,42).Font=new Font(Font.FontFamily,18,FontStyle.Bold);
  Add(prompt,"",26,73,535,30);
  Folder("弹弹play 目录（可选，留空使用番映独立片库）",player,112);
  Add(new Label(),"共享视频目录（可添加多个，包含各自的子目录）",26,186,535,24);
  Add(roots,"",26,213,436,97);roots.HorizontalScrollbar=true;
  Add(new Button(),"添加…",472,212,84,34).Click+=(s,e)=>{using(var d=new FolderBrowserDialog()){
   d.Description="请选择愿意共享的视频目录";if(d.ShowDialog()==DialogResult.OK)AddRoot(d.SelectedPath);
  }};
  Add(new Button(),"移除",472,258,84,34).Click+=(s,e)=>{if(roots.SelectedIndex>=0)roots.Items.RemoveAt(roots.SelectedIndex);};
  Add(new Label(),"头显 IPv4 地址（选填，留空沿用已配对地址或自动发现）",26,322,530,25);
  Add(ip,"",26,350,260,30);
  Add(check,"检查片库",402,346,154,36).Click+=async(s,e)=>await Install(true);
  Add(auto,"登录 Windows 后自动启动",26,385,500,28).Checked=true;
  Add(sync,"同步新观看记录（后台重启可中断下载和做种，需远程访问）",26,415,538,28);
  Add(metadata,"联网补充剧名和封面（向 Bangumi 发送剧名或条目 ID）",26,445,538,28);
  Add(status,"只为当前用户安装。未勾选同步时只读访问弹弹play。",26,479,535,42);
  Add(apply,"安装并连接",355,527,200,46).Click+=async(s,e)=>await Install();
  apply.BackColor=Color.FromArgb(255,191,206);apply.FlatStyle=FlatStyle.Flat;
  FormClosing+=(s,e)=>{if(busy)e.Cancel=true;};
  try{
   var peer=json.Deserialize<Dictionary<string,object>>(File.ReadAllText(Path.Combine(work,"peer.json")));
   paired=System.Text.RegularExpressions.Regex.IsMatch((string)peer["key"],"^[a-f0-9]{64}$")&&Convert.FromBase64String((string)peer["cert"]).Length>0;
  }catch{}
  Add(replace,"重新配对（更换或重置头显）",26,534,303,32).Visible=paired;
  replace.CheckedChanged+=(s,e)=>Mode();
  auto.Checked=Registry.GetValue(@"HKEY_CURRENT_USER\"+runKey,"BanYingConnect",null)!=null||!paired;
  Mode();
  try{
   var cfg=json.Deserialize<Dictionary<string,object>>(File.ReadAllText(Path.Combine(work,"config.json")));
   metadata.Checked=cfg.ContainsKey("metadata")&&(bool)cfg["metadata"];
   sync.Checked=cfg.ContainsKey("writeback")&&(bool)cfg["writeback"];
   player.Text=(string)cfg["player"];if(cfg.ContainsKey("libraries")){foreach(var path in (System.Collections.IEnumerable)cfg["libraries"])AddRoot((string)path);}else AddRoot((string)cfg["library"]);
  }catch{}
  if(!File.Exists(Path.Combine(work,"config.json")))player.Text=DetectPlayer();
 }
 void AddRoot(string path){
  path=Path.GetFullPath(path).TrimEnd('\\')+"\\";
  foreach(string p in roots.Items)if(String.Equals(p,path,StringComparison.OrdinalIgnoreCase))return;
  roots.Items.Add(path);
 }
 static void Save(string name,string value){
  var file=Path.Combine(work,name);
  File.WriteAllText(file+".tmp",value);
  if(File.Exists(file))File.Replace(file+".tmp",file,null);else File.Move(file+".tmp",file);
 }
 async Task Install(bool checkOnly=false){
  if(busy)return;
  bool restart=false;
  try{
   string dir=player.Text.Trim().Trim('"'),address=ip.Text.Trim();
   if(dir!=""&&File.Exists(dir)&&String.Equals(Path.GetFileName(dir),"dandanplay.exe",StringComparison.OrdinalIgnoreCase))dir=Path.GetDirectoryName(dir);
   if(dir!=""&&!ValidPlayer(dir)&&String.Equals(Path.GetFileName(dir.TrimEnd('\\')),"Cache",StringComparison.OrdinalIgnoreCase))
    dir=Path.GetDirectoryName(dir.TrimEnd('\\'))??dir;
   if(dir!=""&&!ValidPlayer(dir)&&!Launchable(dir)){
    var found=RunningPlayer();
    if(found!=""&&MessageBox.Show("检测到正在运行的弹弹play。使用这个目录读取片库？\n"+found,"番映互联",MessageBoxButtons.YesNo)==DialogResult.Yes)dir=found;
   }
   if(dir!=""){
    dir=Path.GetFullPath(dir).TrimEnd('\\');
    if(!Launchable(dir)&&!ValidPlayer(dir))throw new Exception("请选择含 dandanplay.exe 和 LiteDB.dll 的弹弹play 目录。");
   }
   player.Text=dir;
   var paths=new List<string>();foreach(string path in roots.Items){
    if(!Directory.Exists(path))throw new Exception("目录不可用，请检查或移除 "+path);
    paths.Add(path);
   }
   if(paths.Count==0)throw new Exception("请选择要同步的视频目录。");
   if(!checkOnly&&address!=""&&!System.Text.RegularExpressions.Regex.IsMatch(address,@"^\d{1,3}(\.\d{1,3}){3}$"))throw new Exception("请填写头显 IPv4 地址或留空。");
   bool reuse=paired&&!replace.Checked;
   System.Net.IPAddress parsed;
   if(!checkOnly&&address!=""&&(!System.Net.IPAddress.TryParse(address,out parsed)||parsed.ToString()!=address||parsed.GetAddressBytes()[0]==0||parsed.GetAddressBytes()[0]>=224||System.Net.IPAddress.IsLoopback(parsed)))throw new Exception("请填写有效的头显 IPv4 地址。");
   Func<string> settings=()=>json.Serialize(new{metadata=metadata.Checked,player=dir==""?"":Path.GetFullPath(dir),library=paths[0],libraries=paths.ToArray(),writeback=sync.Checked && dir!="",idleRestart=sync.Checked,writebackSince=(long)(DateTime.UtcNow-new DateTime(1970,1,1)).TotalMilliseconds});
   var cfg=settings();
   busy=true;Enabled=false;apply.Enabled=false;check.Enabled=false;status.Text="正在准备运行环境…";
   if(dir!=""){
    status.Text="正在启动或连接弹弹play，等待片库就绪…";
    try{
    await Task.Run(()=>EnsurePlayer(dir));
    status.Text="正在检查弹弹play 数据库与共享目录…";
    var warning=await Task.Run(()=>CheckIndex(cfg));
    if(checkOnly){status.Text=warning;MessageBox.Show(warning+"\n\n仅检查当前填写的目录，未保存设置。","弹弹play 片库检查");return;}
    if(!warning.StartsWith("已匹配")&&MessageBox.Show(warning+"\n\n仍然保存并连接吗？选择「否」返回修改。","片库检查",MessageBoxButtons.YesNo,MessageBoxIcon.Warning,MessageBoxDefaultButton.Button2)!=DialogResult.Yes){status.Text=warning;return;}
    }catch(Exception e){
     if(checkOnly)throw;
     if(MessageBox.Show(e.Message+"\n\n使用番映独立片库继续连接？本次将关闭弹弹play 同步。","番映互联",MessageBoxButtons.YesNo)!=DialogResult.Yes)return;
     player.Text="";
     sync.Checked=false;
     dir="";
     cfg=settings();
    }
   }
   if(checkOnly&&dir==""){
    status.Text="正在扫描共享目录…";
    status.Text=await Task.Run(()=>CheckIndex(cfg,true));
    return;
   }
   restart=Worker()!=null;
   Stop();
   Directory.CreateDirectory(work);
   await Task.Run(()=>Extract(root));
   if(!String.Equals(exe,installed,StringComparison.OrdinalIgnoreCase))File.Copy(exe,installed,true);
   if(reuse){
    if(address!=""){
     var peer=json.Deserialize<Dictionary<string,object>>(File.ReadAllText(Path.Combine(work,"peer.json")));
     peer["ip"]=address;
     Save("peer.json",json.Serialize(peer));
    }
   }else{
    status.Text="正在查找头显，请保持番映配对窗口打开…";
   using(var p=Node("pair.cjs "+address,true)){
    string code=await p.StandardOutput.ReadLineAsync();
    if(code=="NOT_FOUND")throw new Exception("未自动发现头显。请填写头显 IPv4 地址，校园网地址也可手填。");
    if(code==null||!code.StartsWith("CODE "))throw new Exception("未收到配对码。请打开头显「开始配对」，检查地址和网络隔离。");
    bool yes=MessageBox.Show("电脑配对码     "+code.Substring(5)+"\n\n请核对头显显示相同配对码后点「是」，然后在头显上确认连接。","核对配对码",MessageBoxButtons.YesNo,MessageBoxIcon.Question,MessageBoxDefaultButton.Button2)==DialogResult.Yes;
    p.StandardInput.WriteLine(yes?"yes":"no");p.StandardInput.Flush();
    status.Text="请在头显上确认配对…";
    if(await p.StandardOutput.ReadLineAsync()!="OK")throw new Exception("配对已取消或超时，请重新开始配对。");
   }
   paired=true;replace.Visible=true;replace.Checked=false;Mode();
   }
   Save("config.json",cfg);
   using(var k=Registry.CurrentUser.CreateSubKey(runKey)){
    if(auto.Checked)k.SetValue("BanYingConnect",Quote(installed)+" /run");else k.DeleteValue("BanYingConnect",false);
   }
   using(var k=Registry.CurrentUser.CreateSubKey(appKey)){
    k.SetValue("DisplayName","番映互联");k.SetValue("DisplayVersion","3.8.27");k.SetValue("UninstallString",Quote(installed)+" /remove");k.SetValue("ModifyPath",Quote(installed));
   }
   await Task.Run(()=>Start());
   restart=false;status.Text="已保存配对，正在检查头显和片库…";
   string report=await Task.Run(()=>ProbeLibrary());
   busy=false;Enabled=true;
   MessageBox.Show(report,"番映互联");
   if(report.StartsWith("头显已连接。已匹配")||dir==""&&report.StartsWith("头显已连接。"))Close();else status.Text=report;
  }catch(Exception e){status.Text=e.Message;MessageBox.Show(e.Message,"番映互联 · 未完成",MessageBoxButtons.OK,MessageBoxIcon.Warning);if(restart)try{Start();}catch{}}
  finally{busy=false;if(!IsDisposed){Enabled=true;apply.Enabled=true;check.Enabled=true;}}
 }
}
