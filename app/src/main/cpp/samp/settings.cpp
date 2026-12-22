#include "main.h"
#include "settings.h"
#include "vendor/inih/cpp/INIReader.h"
#include "vendor/SimpleIni/SimpleIni.h"
#include "game/game.h"
#include <sys/stat.h>

extern CGame *pGame;

CSettings::CSettings()
{
	FLog("Loading settings..");	

	char buff[0x7F];
	sprintf(buff, "%sSAMP/settings.ini", g_pszStorage);

	INIReader reader(buff);

	if(reader.ParseError() < 0)
	{
		FLog("Error: can't load %s - creating default settings", buff);

		// Create SAMP directory and write a default settings.ini
		// so the game can start without game data being present yet
		char sampDir[0x7F];
		sprintf(sampDir, "%sSAMP", g_pszStorage);
		mkdir(sampDir, 0755);

		FILE* f = fopen(buff, "w");
		if(f) {
			fprintf(f,
				"[client]\n"
				"name=Player\n"
				"host=127.0.0.1\n"
				"port=7777\n"
				"password=\n"
				"version=0.3.7\n"
				"autoaim=false\n"
				"\n"
				"[debug]\n"
				"debug=false\n"
				"online=true\n"
				"\n"
				"[gui]\n"
				"Font=arial.ttf\n"
				"FontSize=30\n"
				"FontOutline=2\n"
				"ChatPosX=325\n"
				"ChatPosY=25\n"
				"ChatSizeX=1150\n"
				"ChatSizeY=220\n"
				"ChatMaxMessages=6\n"
				"SpawnScreenPosX=660\n"
				"SpawnScreenPosY=950\n"
				"SpawnScreenSizeX=600\n"
				"SpawnScreenSizeY=100\n"
				"HealthBarWidth=100\n"
				"HealthBarHeight=10\n"
				"ScoreBoardSizeX=846\n"
				"ScoreBoardSizeY=614\n"
				"PassengerUseTexture=true\n"
				"PassengerTextureSize=30\n"
				"PassengerTexturePosX=120\n"
				"PassengerTexturePosY=430\n"
				"Dialog=true\n"
				"VoiceChatEnable=true\n"
				"VoiceChatKey=66\n"
				"VoiceChatSize=30\n"
				"VoiceChatPosX=1520\n"
				"VoiceChatPosY=480\n"
				"androidkeyboard=false\n"
				"firstperson=true\n"
				"cutout=false\n"
				"fps=false\n"
				"FPSLimit=60\n"
				"hparmourtext=false\n"
				"outfitguns=false\n"
				"pcmoney=false\n"
				"radarrect=false\n"
				"skybox=false\n"
				"snow=false\n"
			);
			fclose(f);
			FLog("Default settings.ini created at %s", buff);
		} else {
			FLog("Failed to create settings.ini, using hardcoded defaults");
		}

		// Re-read now that file exists (or just use all defaults below)
		reader = INIReader(buff);
	}

	// client
	size_t length = 0;
	sprintf(buff, "__android_%d%d", rand() % 1000, rand() % 1000);
	length = reader.Get("client", "name", buff).copy(m_Settings.szNickName, 24);
	m_Settings.szNickName[length] = '\0';
	length = reader.Get("client", "host", "127.0.0.1").copy(m_Settings.szHost, MAX_SETTINGS_STRING);
	m_Settings.szHost[length] = '\0';
	length = reader.Get("client", "password", "").copy(m_Settings.szPassword, MAX_SETTINGS_STRING);
	m_Settings.szPassword[length] = '\0';
    length = reader.Get("client", "version", "0.3.7").copy(m_Settings.szVersion, MAX_SETTINGS_STRING);
    m_Settings.szVersion[length] = '\0';
	m_Settings.iPort = reader.GetInteger("client", "port", 7777);
    m_Settings.bAutoAim = reader.GetBoolean("client", "autoaim", false);

	// debug
	m_Settings.bDebug = reader.GetBoolean("debug", "debug", false);
	m_Settings.bOnline = reader.GetBoolean("debug", "online", true);

	// gui
	length = reader.Get("gui", "Font", "arial.ttf").copy(m_Settings.szFont, MAX_SETTINGS_STRING);
	m_Settings.szFont[length] = '\0';
	m_Settings.fFontSize = reader.GetReal("gui", "FontSize", 30.0f);
	m_Settings.iFontOutline = reader.GetInteger("gui", "FontOutline", 2);

	// chat
	m_Settings.fChatPosX = reader.GetReal("gui", "ChatPosX", 325.0f);
	m_Settings.fChatPosY = reader.GetReal("gui", "ChatPosY", 25.0f);
	m_Settings.fChatSizeX = reader.GetReal("gui", "ChatSizeX", 1150.0f);
	m_Settings.fChatSizeY = reader.GetReal("gui", "ChatSizeY", 220.0f);
	m_Settings.iChatMaxMessages = reader.GetInteger("gui", "ChatMaxMessages", 6);

	// spawnscreen
	m_Settings.fSpawnScreenPosX = reader.GetReal("gui", "SpawnScreenPosX", 660.0f);
	m_Settings.fSpawnScreenPosY = reader.GetReal("gui", "SpawnScreenPosY", 950.0f);
	m_Settings.fSpawnScreenSizeX = reader.GetReal("gui", "SpawnScreenSizeX", 600.0f);
	m_Settings.fSpawnScreenSizeY = reader.GetReal("gui", "SpawnScreenSizeY", 100.0f);

	// nametags
	m_Settings.fHealthBarWidth = reader.GetReal("gui", "HealthBarWidth", 100.0f);
	m_Settings.fHealthBarHeight = reader.GetReal("gui", "HealthBarHeight", 10.0f);

	// scoreboard
	m_Settings.fScoreBoardSizeX = reader.GetReal("gui", "ScoreBoardSizeX", 846.0f);
	m_Settings.fScoreBoardSizeY = reader.GetReal("gui", "ScoreBoardSizeY", 614.0f);

	// passenger
	m_Settings.bPassengerUseTexture = reader.GetBoolean("gui", "PassengerUseTexture", true);
	m_Settings.fPassengerTextureSize = reader.GetReal("gui", "PassengerTextureSize", 30.0f);
	m_Settings.fPassengerTextureX = reader.GetReal("gui", "PassengerTexturePosX", 120.0f);
	m_Settings.fPassengerTextureY = reader.GetReal("gui", "PassengerTexturePosY", 430.0f);

	m_Settings.iDialog = reader.GetBoolean("gui", "Dialog", true);

	m_Settings.bVoiceChatEnable = reader.GetBoolean("gui", "VoiceChatEnable", true);
	m_Settings.iVoiceChatKey = reader.GetInteger("gui", "VoiceChatKey", 66);
	m_Settings.fVoiceChatSize = reader.GetReal("gui", "VoiceChatSize", 30.0f);
	m_Settings.fVoiceChatPosX = reader.GetReal("gui", "VoiceChatPosX", 1520.0f);
	m_Settings.fVoiceChatPosY = reader.GetReal("gui", "VoiceChatPosY", 480.0f);

	m_Settings.iAndroidKeyboard = reader.GetBoolean("gui", "androidkeyboard", false);
	m_Settings.iFirstPerson = reader.GetBoolean("gui", "firstperson", true);
	m_Settings.iCutout = reader.GetBoolean("gui", "cutout", false);
	m_Settings.iFPSCounter = reader.GetBoolean("gui", "fps", false);
	m_Settings.iFPSCount = reader.GetInteger("gui", "FPSLimit", 60);
	m_Settings.iHPArmourText = reader.GetBoolean("gui", "hparmourtext", false);
	m_Settings.iOutfitGuns = reader.GetBoolean("gui", "outfitguns", false);
	m_Settings.iPCMoney = reader.GetBoolean("gui", "pcmoney", false);
	m_Settings.iRadarRect = reader.GetBoolean("gui", "radarrect", false);
	m_Settings.iSkyBox = reader.GetBoolean("gui", "skybox", false);
	m_Settings.iSnow = reader.GetBoolean("gui", "snow", false);
	FLog("Settings loaded.");
}

const stSettings& CSettings::GetReadOnly()
{
    return m_Settings;
}

stSettings& CSettings::GetWrite()
{
    return m_Settings;
}