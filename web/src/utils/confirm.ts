import { ElMessageBox } from 'element-plus'

/**
 * 二次确认的共享 helper（#512）：统一「确定/取消」与 warning 图标，
 * 用户取消或关闭弹窗（reject）统一落为 false，调用方无需重复 try/catch。
 */
export async function confirmAction(message: string, title: string): Promise<boolean> {
  try {
    await ElMessageBox.confirm(message, title, {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      type: 'warning',
    })
    return true
  } catch {
    return false
  }
}
