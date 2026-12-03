export type Storage = '냉장' | '냉동' | '실온';

export type IngredientInput = {
  name: string;
  quantity: number;
  unit: string;
  bought: string;
  expiry: string;
  storage: Storage;
};

export type Ingredient = IngredientInput & { id: string };

export type Recognition = {
  id: string;
  name: string;
  quantity: number;
  unit: string;
  bought: string;
  expiry: string;
  storage: Storage;
};

export type RecipeResponse = {
  id: string;
  name: string;
  minutes: number;
  ingredients: string[];
  steps: string[];
  matchPercent: number;
  missingIngredients: string[];
  urgentIngredientCount: number;
  reason?: string;
};

export type Session = {
  id: string;
  name: string;
  token: string;
};

export const apiConfig = {
  baseUrl: '',
  routes: {
    login: '',
    signup: '',
    ingredients: '',
    ingredientDetail: '',
    recognize: '',
    registerBatch: '',
    recommendations: '',
  },
};

export const isApiEnabled = () => Boolean(apiConfig.baseUrl.trim());

type RequestOptions = {
  method?: 'GET' | 'POST' | 'PATCH' | 'DELETE';
  body?: unknown;
  token?: string;
};

async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  if (!isApiEnabled() || !path) {
    throw new Error('백엔드 주소 또는 API 경로를 설정해 주세요.');
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 15000);
  try {
    const headers: Record<string, string> = { Accept: 'application/json' };
    if (options.body !== undefined) headers['Content-Type'] = 'application/json';
    if (options.token) headers.Authorization = 'Bearer ' + options.token;

    const response = await fetch(
      apiConfig.baseUrl.replace(/\/$/, '') + '/' + path.replace(/^\//, ''),
      {
        method: options.method || 'GET',
        headers,
        body: options.body === undefined ? undefined : JSON.stringify(options.body),
        signal: controller.signal,
      },
    );

    if (!response.ok) {
      throw new Error('서버 요청 실패 (' + response.status + ')');
    }
    const text = await response.text();
    return text ? JSON.parse(text) as T : undefined as T;
  } catch (error) {
    if (error instanceof Error && error.name === 'AbortError') {
      throw new Error('서버 응답 시간이 초과되었습니다.');
    }
    throw error;
  } finally {
    clearTimeout(timer);
  }
}

const detailPath = (id: string) =>
  apiConfig.routes.ingredientDetail.replace('{id}', encodeURIComponent(id));

export const fridgeApi = {
  login: (id: string, password: string) =>
    request<Session>(apiConfig.routes.login, {
      method: 'POST', body: { id, password },
    }),

  signup: (id: string, password: string, name: string) =>
    request<Session>(apiConfig.routes.signup, {
      method: 'POST', body: { id, password, name },
    }),

  list: (token: string) =>
    request<Ingredient[]>(apiConfig.routes.ingredients, { token }),

  create: (ingredient: IngredientInput, token: string) =>
    request<Ingredient>(apiConfig.routes.ingredients, {
      method: 'POST', body: ingredient, token,
    }),

  update: (id: string, ingredient: IngredientInput, token: string) =>
    request<Ingredient>(detailPath(id), {
      method: 'PATCH', body: ingredient, token,
    }),

  remove: (id: string, token: string) =>
    request<void>(detailPath(id), { method: 'DELETE', token }),

  recognize: (imageBase64: string, mimeType: string, token: string) =>
    request<Recognition[]>(apiConfig.routes.recognize, {
      method: 'POST', body: { imageBase64, mimeType }, token,
    }),

  registerBatch: (ingredients: IngredientInput[], token: string) =>
    request<void>(apiConfig.routes.registerBatch, {
      method: 'POST', body: { ingredients }, token,
    }),

  recommendations: (token: string) =>
    request<RecipeResponse[]>(apiConfig.routes.recommendations, { token }),
};
