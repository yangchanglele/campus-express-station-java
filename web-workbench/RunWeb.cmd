@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0.."
if not exist "classes-web" mkdir "classes-web"
javac --release 17 -encoding UTF-8 -cp "lib/*" -d classes-web src/station/CarrierDetector.java src/station/LoginGuard.java src/station/StationEventFilter.java src/station/StationMappers.java src/station/Models.java src/station/QrCode.java src/station/Db.java src/station/Sql.java src/station/Passwords.java src/station/SlotStrategy.java src/station/LeastLoadedZone.java src/station/FeePolicy.java src/station/StartedDayFee.java src/station/CappedDayFee.java src/station/ShippingFeePolicy.java src/station/TieredWeightShippingFee.java src/station/AlipayConfig.java src/station/PersonalPayConfig.java src/station/PaymentGateway.java src/station/AlipaySandboxGateway.java src/station/SmsConfig.java src/station/SmsTransport.java src/station/MultiChannelSmsGateway.java src/station/MailConfig.java src/station/MailTransport.java src/station/QqSmtpTransport.java src/station/ExpiryReminderEngine.java src/station/EmailVerificationService.java src/station/Bootstrap.java src/station/StationService.java web-workbench/src/station/WebJson.java web-workbench/src/station/WebHttp.java web-workbench/src/station/WebServer.java
if errorlevel 1 exit /b 1
set STATION_WEB_ROOT=web-workbench\web
set STATION_DATA_DIR=web-workbench\data
echo Starting Campus Express Web Workbench on http://127.0.0.1:18960/ ...
java -Dfile.encoding=UTF-8 -cp "classes-web;lib/*" station.WebServer %*
