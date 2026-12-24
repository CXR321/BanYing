param([ValidateSet('Allow','Remove')][string]$Mode='Allow')
$ErrorActionPreference='Stop'
$ruleName='BanYingClipReviewIPv6'
$node=(Get-Command node.exe -CommandType Application).Source
$old=Get-NetFirewallRule -PolicyStore ActiveStore -Name $ruleName -ErrorAction SilentlyContinue
if($old){
 $old | Remove-NetFirewallRule
}
if($Mode -eq 'Allow'){
 $addr=Get-NetIPAddress -AddressFamily IPv6 -AddressState Preferred | Where-Object {$_.IPAddress -match '^[23]'} | Select-Object -First 1
 if(!$addr){throw 'No public IPv6 address available'}
 New-NetFirewallRule -PolicyStore ActiveStore -Name $ruleName -DisplayName 'BanYing guest clips IPv6 39148' -Direction Inbound -Program $node -LocalAddress $addr.IPAddress -LocalPort 39148 -Protocol TCP -Action Allow -Profile Any -RemoteAddress '2000::/3' | Out-Null
}
