export const demoPath = '/demo/ma'
export const embedPath = '/embed/ma'

export function isPage(pathname: string, route: string) {
  return pathname === route || pathname === route + '/'
}

export const embedMessages = {
  focus: 'matrix:ma:focus',
  close: 'matrix:ma:close',
} as const
