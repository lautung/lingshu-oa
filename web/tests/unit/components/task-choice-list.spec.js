import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import TaskChoiceList from '@/components/TaskChoiceList.vue'

describe('TaskChoiceList', () => {
  it('按钮可访问名称包含挂起/超时/催办状态文本', () => {
    const wrapper = mount(TaskChoiceList, {
      props: {
        tasks: [
          { taskId: 't-1', label: '一审', suspended: true },
          { taskId: 't-2', label: '二审', overdue: true, autoUrged: true },
        ],
        selectedTaskId: 't-1',
      },
    })
    const buttons = wrapper.findAll('button.task-choice')
    expect(buttons).toHaveLength(2)
    expect(buttons[0].attributes('aria-label')).toBe('处理任务：一审（等待加签人处理）')
    expect(buttons[1].attributes('aria-label')).toBe('处理任务：二审（已超时，已催办）')
  })
})
