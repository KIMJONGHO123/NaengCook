module.exports = ({ config }) => {
  const nativeAppKey = process.env.EXPO_PUBLIC_KAKAO_NATIVE_APP_KEY ?? '';
  const plugins = (config.plugins ?? []).filter(plugin =>
    plugin !== '@react-native-kakao/core' && plugin !== 'expo-build-properties'
  );

  plugins.push([
    'expo-build-properties',
    {
      android: {
        extraMavenRepos: ['https://devrepo.kakao.com/nexus/content/groups/public/'],
        // 릴리스 APK는 기본적으로 HTTP를 막는다. 로컬 서버(http://<LAN IP>:8080) 접속에 필요하다.
        usesCleartextTraffic: true,
      },
    },
  ]);
  if (!nativeAppKey) {
    console.warn('[NaengCook] EXPO_PUBLIC_KAKAO_NATIVE_APP_KEY가 비어 있어 카카오 SDK 없이 빌드합니다.');
  } else {
    plugins.push([
      '@react-native-kakao/core',
      {
        nativeAppKey,
        android: { authCodeHandlerActivity: true },
        ios: { handleKakaoOpenUrl: true },
      },
    ]);
  }

  return {
    ...config,
    android: {
      ...config.android,
      package: 'com.naengcook.mobile',
    },
    ios: {
      ...config.ios,
      bundleIdentifier: 'com.naengcook.mobile',
    },
    plugins,
  };
};
