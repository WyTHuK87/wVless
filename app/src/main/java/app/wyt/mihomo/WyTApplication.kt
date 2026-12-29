package app.wyt.mihomo

import android.app.Application
import android.content.Context
import com.github.kr328.clash.common.Global

class WyTApplication : Application() {
    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        Global.init(this)
    }

    override fun onTerminate() {
        Global.destroy()
        super.onTerminate()
    }
}
