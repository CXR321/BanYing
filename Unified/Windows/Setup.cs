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
[assembly:AssemblyVersion("3.8.19.0")]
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
 static string ProbeLibrary(){
  try{
   var pair=json.Deserialize<Dictionary<string,object>>(File.ReadAllText(Path.Combine(work,"peer.json")));
   using(var client=new System.Net.WebClient()){
    client.Proxy=null;client.Encoding=System.Text.Encoding.UTF8;
    client.Headers["x-shelf"]=(string)pair["key"];
    for(int i=0;i<30;i++){
     System.Threading.Thread.Sleep(500);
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
 TextBox player=new TextBox(),ip=new TextBox();
 ListBox roots=new ListBox();
 Label status=new Label();Button apply=new Button();CheckBox auto=new CheckBox(),sync=new CheckBox();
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
  ClientSize=new Size(584,566);
  Add(new Label(),"把电脑片库带进番映",24,21,535,42).Font=new Font(Font.FontFamily,18,FontStyle.Bold);
  Add(prompt,"",26,73,535,30);
  Folder("弹弹play 便携版目录（选填，不用时留空）",player,112);
  Add(new Label(),"共享视频目录（可添加多个，包含各自的子目录）",26,186,535,24);
  Add(roots,"",26,213,436,97);roots.HorizontalScrollbar=true;
  Add(new Button(),"添加…",472,212,84,34).Click+=(s,e)=>{using(var d=new FolderBrowserDialog()){
   d.Description="请选择愿意共享的视频目录";if(d.ShowDialog()==DialogResult.OK)AddRoot(d.SelectedPath);
  }};
  Add(new Button(),"移除",472,258,84,34).Click+=(s,e)=>{if(roots.SelectedIndex>=0)roots.Items.RemoveAt(roots.SelectedIndex);};
  Add(new Label(),"头显 IPv4 地址（选填，留空沿用已配对地址或自动发现）",26,322,530,25);
  Add(ip,"",26,350,260,30);
  Add(auto,"登录 Windows 后自动启动",26,385,500,28).Checked=true;
  Add(sync,"同步新观看记录（后台重启可中断下载和做种，需远程访问）",26,415,538,28);
  Add(status,"只为当前用户安装。未勾选同步时只读访问弹弹play。",26,448,535,42);
  Add(apply,"安装并连接",355,496,200,46).Click+=async(s,e)=>await Install();
  apply.BackColor=Color.FromArgb(255,191,206);apply.FlatStyle=FlatStyle.Flat;
  FormClosing+=(s,e)=>{if(busy)e.Cancel=true;};
  try{
   var peer=json.Deserialize<Dictionary<string,object>>(File.ReadAllText(Path.Combine(work,"peer.json")));
   paired=System.Text.RegularExpressions.Regex.IsMatch((string)peer["key"],"^[a-f0-9]{64}$")&&Convert.FromBase64String((string)peer["cert"]).Length>0;
  }catch{}
  Add(replace,"重新配对（更换或重置头显）",26,503,303,32).Visible=paired;
  replace.CheckedChanged+=(s,e)=>Mode();
  auto.Checked=Registry.GetValue(@"HKEY_CURRENT_USER\"+runKey,"BanYingConnect",null)!=null||!paired;
  Mode();
  try{
   var cfg=json.Deserialize<Dictionary<string,object>>(File.ReadAllText(Path.Combine(work,"config.json")));
   sync.Checked=cfg.ContainsKey("writeback")&&(bool)cfg["writeback"];
   player.Text=(string)cfg["player"];if(cfg.ContainsKey("libraries")){foreach(var path in (System.Collections.IEnumerable)cfg["libraries"])AddRoot((string)path);}else AddRoot((string)cfg["library"]);
  }catch{}
  if(player.Text=="")foreach(var p in Process.GetProcessesByName("dandanplay"))try{var path=Path.GetDirectoryName(p.MainModule.FileName);if(File.Exists(Path.Combine(path,"Cache","dandanplay.litedb"))&&File.Exists(Path.Combine(path,"LiteDB.dll")))player.Text=path;break;}catch{}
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
 async Task Install(){
  if(busy)return;
  bool restart=false;
  try{
   string dir=player.Text.Trim().Trim('"'),address=ip.Text.Trim();
   if(dir!=""&&(!File.Exists(Path.Combine(dir,"Cache","dandanplay.litedb"))||!File.Exists(Path.Combine(dir,"LiteDB.dll"))))throw new Exception("请选择弹弹play 便携版目录，需包含 Cache 和 LiteDB.dll。");
   var paths=new List<string>();foreach(string path in roots.Items){
    if(!Directory.Exists(path))throw new Exception("目录不可用，请检查或移除 "+path);
    paths.Add(path);
   }
   if(dir=="" && Process.GetProcessesByName("dandanplay").Length>0 &&
      MessageBox.Show("没有识别到弹弹play 便携版目录。继续将只共享视频文件，不能读取番剧关联。继续安装吗？","番映互联",MessageBoxButtons.YesNo)!=DialogResult.Yes)return;
   if(paths.Count==0)throw new Exception("请选择要同步的视频目录。");
   if(address!=""&&!System.Text.RegularExpressions.Regex.IsMatch(address,@"^\d{1,3}(\.\d{1,3}){3}$"))throw new Exception("请填写头显 IPv4 地址或留空。");
   bool reuse=paired&&!replace.Checked;
   System.Net.IPAddress parsed;
   if(address!=""&&(!System.Net.IPAddress.TryParse(address,out parsed)||parsed.ToString()!=address||parsed.GetAddressBytes()[0]==0||parsed.GetAddressBytes()[0]>=224||System.Net.IPAddress.IsLoopback(parsed)))throw new Exception("请填写有效的头显 IPv4 地址。");
   var cfg=json.Serialize(new{player=dir==""?"":Path.GetFullPath(dir),library=paths[0],libraries=paths.ToArray(),writeback=sync.Checked && dir!="",idleRestart=sync.Checked,writebackSince=(long)(DateTime.UtcNow-new DateTime(1970,1,1)).TotalMilliseconds});
   busy=true;apply.Enabled=false;status.Text="正在准备运行环境…";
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
    k.SetValue("DisplayName","番映互联");k.SetValue("DisplayVersion","3.8.19");k.SetValue("UninstallString",Quote(installed)+" /remove");k.SetValue("ModifyPath",Quote(installed));
   }
   await Task.Run(()=>Start());
   restart=false;status.Text="已保存配对，正在检查头显和片库…";
   string report=await Task.Run(()=>ProbeLibrary());
   busy=false;
   MessageBox.Show(report,"番映互联");
   Close();
  }catch(Exception e){status.Text=e.Message;if(restart)try{Start();}catch{}}
  finally{busy=false;apply.Enabled=true;}
 }
}
