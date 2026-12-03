import { useState } from 'react';
import {
  View,
  Text,
  ScrollView,
  Pressable,
  StyleSheet,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

// 임시데이터 정리본입니다!!!! 
const ingredients = [
  { id: 1, name: '달걀', emoji: '🥚', count: '5 남음', dday: '' },
  { id: 2, name: '토마토', emoji: '🍅', count: '4개 남음', dday: 'D-2' },
  { id: 3, name: '두부', emoji: '⬜', count: '3모 남음', dday: 'D-3' },
  { id: 4, name: '대파', emoji: '🥬', count: '1개 남음', dday: '' },
];

export default function HomeScreen() {
  const [showMenu, setShowMenu] = useState(false);

  return (
    <SafeAreaView style={styles.container}>
      <ScrollView contentContainerStyle={styles.content}>

        {/* 상단 인사말 */}
        <Text style={styles.greeting}>좋은 하루 입니다!</Text>
        <Text style={styles.title}>
          오늘의 냉장고,{'\n'}어떤 것 부터 정리할까요?
        </Text>

        {/* 유통기한 알림 창 */}
        <View style={styles.alertCard}>
          <Text style={styles.alertTitle}>
            유통기한 임박 1개
          </Text>

          <Text style={styles.description}>
            여기에서는 두부를 먼저 사용하면 좋아요.
            {'\n'}남은 재료로 만들 수 있는 메뉴를 추천해 드릴게요.
          </Text>

          <Pressable
            style={styles.button}
            onPress={() => setShowMenu(!showMenu)}
          >
            <Text style={styles.buttonText}>
              {showMenu ? '추천 닫기' : '메뉴 추천받기'}
            </Text>
          </Pressable>
        </View>

        {/* 내 냉장고 */}
        <View style={styles.sectionHeader}>
          <Text style={styles.sectionTitle}>내 냉장고</Text>
          <Text style={styles.more}>4개 재료 ›</Text>
        </View>

        <View style={styles.grid}>
          {ingredients.map((item) => (
            <View key={item.id} style={styles.ingredientCard}>
              <Text style={styles.emoji}>{item.emoji}</Text>
              <Text style={styles.ingredientName}>
                {item.name}
              </Text>
              <Text style={styles.count}>{item.count}</Text>

              {item.dday !== '' && (
                <Text style={styles.dday}>
                  {item.dday} · 먼저 먹기
                </Text>
              )}
            </View>
          ))}
        </View>

        {/* 오늘의 추천 메뉴 */}
        <Text style={styles.sectionTitle}>오늘의 추천</Text>

        <View style={styles.recipeCard}>
          <Text style={styles.recipeEmoji}>🍳</Text>
          <Text style={styles.recipeTitle}>
            토마토 달걀볶음
          </Text>
          <Text style={styles.recipeInfo}>
            냉장고 속 재료로 간단하게 만들어 보세요!
          </Text>
          <Text style={styles.match}>보유 재료 2개 사용</Text>
        </View>

        {showMenu && (
          <View style={styles.resultCard}>
            <Text style={styles.sectionTitle}>
              추천 메뉴!
            </Text>
            <Text style={styles.description}>
              오늘은 토마토 달걀볶음 어떠세요?
              {'\n'}달걀과 토마토를 활용할 수 있답니다.
            </Text>
          </View>
        )}

      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#EDF5FF',
  },
  content: {
    padding: 24,
    paddingBottom: 50,
  },
  greeting: {
    fontSize: 16,
    color: '#718096',
    marginTop: 15,
  },
  title: {
    fontSize: 29,
    fontWeight: '800',
    color: '#1B304B',
    marginTop: 10,
    marginBottom: 28,
    lineHeight: 40,
  },
  alertCard: {
    backgroundColor: '#DCEBFF',
    borderRadius: 25,
    padding: 24,
    marginBottom: 30,
  },
  alertTitle: {
    fontSize: 22,
    fontWeight: '700',
    color: '#193A65',
    marginBottom: 12,
  },
  description: {
    fontSize: 15,
    lineHeight: 24,
    color: '#53677E',
  },
  button: {
    backgroundColor: '#3173D6',
    paddingVertical: 14,
    paddingHorizontal: 20,
    borderRadius: 15,
    alignSelf: 'flex-start',
    marginTop: 20,
  },
  buttonText: {
    color: '#FFFFFF',
    fontSize: 15,
    fontWeight: '700',
  },
  sectionHeader: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 16,
  },
  sectionTitle: {
    fontSize: 21,
    fontWeight: '700',
    color: '#1B304B',
    marginBottom: 15,
  },
  more: {
    color: '#8294AA',
    fontSize: 14,
  },
  grid: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    justifyContent: 'space-between',
    marginBottom: 30,
  },
  ingredientCard: {
    width: '48%',
    backgroundColor: '#FFFFFF',
    borderRadius: 20,
    padding: 18,
    marginBottom: 14,
    minHeight: 165,
  },
  emoji: {
    fontSize: 34,
    marginBottom: 12,
  },
  ingredientName: {
    fontSize: 18,
    fontWeight: '700',
    color: '#24364A',
  },
  count: {
    color: '#8995A4',
    fontSize: 14,
    marginTop: 5,
  },
  dday: {
    color: '#DC675E',
    fontWeight: '600',
    fontSize: 13,
    marginTop: 10,
  },
  recipeCard: {
    backgroundColor: '#C5DEFF',
    borderRadius: 25,
    padding: 24,
    marginBottom: 20,
  },
  recipeEmoji: {
    fontSize: 42,
    marginBottom: 15,
  },
  recipeTitle: {
    fontSize: 22,
    fontWeight: '700',
    color: '#193A65',
  },
  recipeInfo: {
    color: '#53677E',
    fontSize: 14,
    marginTop: 10,
  },
  match: {
    color: '#3173D6',
    fontWeight: '700',
    marginTop: 16,
  },
  resultCard: {
    backgroundColor: '#FFFFFF',
    padding: 20,
    borderRadius: 20,
  },
});
