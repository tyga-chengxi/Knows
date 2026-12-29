declare const uni: {
  request: (options: any) => any
  login: (options: any) => any
  showToast: (options: any) => void
  showModal: (options: any) => void
  getStorageSync: (key: string) => any
  setStorageSync: (key: string, value: any) => void
  removeStorageSync: (key: string) => void
  navigateTo: (options: any) => void
  redirectTo: (options: any) => void
  reLaunch: (options: any) => void
  switchTab: (options: any) => void
  navigateBack: (options?: any) => void
}
