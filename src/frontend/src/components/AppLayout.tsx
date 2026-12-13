import { NavLink, Outlet } from 'react-router'

function menuClass({ isActive }: { isActive: boolean }) {
  return isActive ? 'font-semibold text-indigo-600' : 'text-slate-500 hover:text-slate-900'
}

/** The frame around every screen: the menu on top, and the screen for the current URL below it. */
export default function AppLayout() {
  return (
    <>
      <header className="border-b border-slate-200">
        <nav className="mx-auto flex max-w-4xl flex-wrap items-center gap-4 px-6 py-3 text-sm whitespace-nowrap max-[380px]:gap-2 max-[380px]:px-4 max-[380px]:text-xs">
          <span className="mr-2 font-bold">FLO-FLOW</span>
          {/* end: only "/" itself counts as this menu's page, not every URL under it. */}
          <NavLink to="/" end className={menuClass}>
            업로드 목록
          </NavLink>
          <NavLink to="/upload" className={menuClass}>
            파일 올리기
          </NavLink>
          <NavLink to="/ingest-batches" className={menuClass}>
            배치 목록
          </NavLink>
        </nav>
      </header>
      <main className="mx-auto max-w-4xl p-6">
        <Outlet />
      </main>
    </>
  )
}
